package com.reprise.app.journey

import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToLog
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.reprise.app.BuildConfig
import com.reprise.app.MainActivity
import com.reprise.app.RepriseApplication
import com.reprise.app.data.db.OutboxRepository
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.LocalDate
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Long enough for a WorkManager sync over the emulator's network, short enough to fail a stuck run. */
const val JOURNEY_TIMEOUT = 60_000L

/**
 * A journey against the local stack (`spring-boot:run`, dev profile), not a fake: the app's own
 * container, the real network and the real WorkManager. The primary account comes from the
 * instrumentation arguments `journeyEmail`, `journeyPassword` and `journeyInvite`. On a fresh database
 * the first run registers it with the bootstrap invite. A named [account] gets its own invitation.
 */
class JourneyRig(
    private val account: String? = null,
) {
    private val app = ApplicationProvider.getApplicationContext<RepriseApplication>()
    val container get() = app.container
    private val args = InstrumentationRegistry.getArguments()
    private val adminEmail = args.getString("journeyEmail") ?: "journey@reprise.test"
    private val email =
        account?.let { "${adminEmail.substringBefore('@')}+$it@${adminEmail.substringAfter('@')}" } ?: adminEmail
    internal val password = args.getString("journeyPassword") ?: "journey-password-1"
    private val invite = args.getString("journeyInvite") ?: "journey-bootstrap"
    private val recipientEmail = args.getString("journeyRecipientEmail") ?: "journey-recipient@reprise.test"
    private val recipientPassword = args.getString("journeyRecipientPassword") ?: "journey-recipient-password-1"
    private val apiBase =
        BuildConfig.API_BASE_URL.toUri().also {
            check(BuildConfig.DEBUG && it.host in setOf("10.0.2.2", "localhost", "127.0.0.1")) {
                "Journeys require a debug build pointed at the local API"
            }
        }
    private val http = OkHttpClient()
    private val json = "application/json".toMediaType()

    /** A phone that never signed in: no tokens, no rows, no scheduled sync, and a network. */
    fun reset() {
        // The local stack sits on a private address (src/debug/AndroidManifest.xml says why).
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(app.packageName, "android.permission.ACCESS_LOCAL_NETWORK")
        // The rest alert's; granted, frame 25's ask stays away from the session screen.
        automation.grantRuntimePermission(app.packageName, "android.permission.POST_NOTIFICATIONS")
        airplaneMode(false)
        runBlocking {
            container.scheduler.cancelAll()
            withContext(Dispatchers.IO) { container.db.clearAllTables() }
            container.tokens.clear()
            container.statsCache.dropAll()
            container.units.clearDeletionSchedule()
            container.reminderScheduler.cancel()
        }
    }

    /**
     * Opens the app, and only then reaches the API: from API 35 the firewall cuts an app with nothing
     * on screen (`blocked=APP_BACKGROUND`), the instrumentation's own calls included.
     */
    fun launch(): ActivityScenario<MainActivity> =
        ActivityScenario.launch(MainActivity::class.java).also { ensureAccount() }

    /** Clear test-owned records while the activity can still reach the local API. */
    fun withFixtures(
        compose: ComposeTestRule,
        vararg paths: String,
        journey: () -> Unit,
    ) {
        var diagnosed = false
        try {
            checkNotNull(account) { "Fixture cleanup requires a dedicated journey account" }
            launch().use {
                clearFixtures(paths)
                AutoCloseable {
                    airplaneMode(false)
                    compose.waitUntil(JOURNEY_TIMEOUT) { online() }
                    clearFixtures(paths)
                }.use {
                    runCatching(journey)
                        .onFailure {
                            logFailureTrees(compose)
                            diagnosed = true
                        }.getOrThrow()
                }
            }
        } catch (failure: Throwable) {
            if (!diagnosed) logFailureTrees(compose)
            throw failure
        }
    }

    private fun logFailureTrees(compose: ComposeTestRule) {
        runCatching { compose.onRoot(useUnmergedTree = true).printToLog("JOURNEY") }
        runCatching {
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            Log.i("JOURNEY", "Active window accessibility hierarchy")
            automation.rootInActiveWindow?.logHierarchy("")
        }
    }

    private fun AccessibilityNodeInfo.logHierarchy(indent: String) {
        val bounds = Rect().also(::getBoundsInScreen)
        Log.i(
            "JOURNEY",
            "$indent$packageName/$className id=$viewIdResourceName text=$text desc=$contentDescription " +
                "clickable=$isClickable visible=$isVisibleToUser bounds=$bounds",
        )
        for (index in 0 until childCount) {
            getChild(index)?.logHierarchy("$indent  ")
        }
    }

    private fun clearFixtures(paths: Array<out String>) {
        if (paths.isEmpty()) return
        val token = token()
        for (path in paths) {
            call("GET", "$path?limit=100", token).items().forEach { row ->
                call("DELETE", "$path/${row.id}", token, ifMatch = row.version)
            }
        }
    }

    /** [withEnter]: submit with the keyboard's Enter, through the input stack, instead of the button. */
    @OptIn(ExperimentalTestApi::class)
    fun signIn(
        compose: ComposeTestRule,
        withEnter: Boolean = false,
        asRecipient: Boolean = false,
    ) {
        compose.waitUntilAtLeastOneExists(
            hasText("Your training, on this phone, even without signal."),
            JOURNEY_TIMEOUT,
        )
        compose
            .onNode(
                hasSetTextAction() and hasText("Email"),
            ).performTextInput(if (asRecipient) recipientEmail else email)
        compose
            .onNode(
                hasSetTextAction() and hasText("Password"),
            ).performTextInput(if (asRecipient) recipientPassword else password)
        if (withEnter) {
            // The password field holds focus from typing, so the key lands there.
            shell("input keyevent KEYCODE_ENTER")
        } else {
            // The keyboard is up from the second journey on, and covers the button until it scrolls.
            compose.onNode(hasText("Sign in") and hasClickAction()).performScrollTo().performClick()
        }
        // Signed in lands on Train (Today); only Today offers an empty session.
        compose.waitUntilAtLeastOneExists(hasText("Empty session"), JOURNEY_TIMEOUT)
    }

    /** A tab of the navigation bar. */
    fun openTab(
        compose: ComposeTestRule,
        label: String,
    ) {
        compose.onNode(hasText(label) and hasClickAction()).performClick()
    }

    /** Settings, where the sync line and "Sync now" live. */
    @OptIn(ExperimentalTestApi::class)
    fun openSettings(compose: ComposeTestRule) {
        openTab(compose, "Settings")
        compose.waitUntilAtLeastOneExists(hasText("Sync now"), JOURNEY_TIMEOUT)
    }

    /** `cmd connectivity` waits for the switch; reading the output to its end waits for `cmd`. */
    fun airplaneMode(on: Boolean) {
        shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}")
    }

    fun online(): Boolean = runBlocking { container.online.first() }

    private fun shell(command: String) {
        shellOutput(command)
    }

    internal fun shellOutput(command: String): String {
        val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
    }

    /** The power key's sleep: the screen goes off and the activity stops, as in a pocket. */
    fun lock() = shell("input keyevent KEYCODE_SLEEP")

    /** Screen on and the keyguard gone (the emulator has no lock code). */
    fun wake() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    /** The system back key, through the input stack rather than the test's own dispatcher. */
    fun pressBack() = shell("input keyevent KEYCODE_BACK")

    /** A local write the way a screen would queue it; 55a has no screen that writes yet. */
    fun queue(
        entityType: String,
        entityId: String,
        baseVersion: Int?,
        payload: JsonObject,
    ) = runBlocking {
        val now = Clock.System.now().toString()
        OutboxRepository(container.db).enqueue(
            OutboxMutation(entityType, entityId, SyncOperation.UPSERT, baseVersion, now, payload, now),
        )
    }

    /** What the phone's mirror holds for one row, as JSON. */
    fun mirrored(
        entityType: String,
        id: String,
    ): JsonObject? =
        runBlocking {
            container.db
                .mirror()
                .get(entityType, id)
                ?.let { Json.parseToJsonElement(it.data).jsonObject }
        }

    // The second client: another device on the same account, talking to the API directly.

    fun places(): List<JsonObject> = call("GET", "/places", token()).jsonArray.map { it.jsonObject }

    fun symptoms(): List<JsonObject> = call("GET", "/symptoms?limit=200", token()).items()

    fun symptomIssues(): List<JsonObject> = call("GET", "/symptom-issues?limit=200", token()).items()

    fun setAccountTimeZone(zone: String) {
        call("PATCH", "/users/me", token(), buildJsonObject { put("timezone", zone) })
    }

    fun reminders(): List<JsonObject> = call("GET", "/notifications/reminders", token()).jsonArray.map { it.jsonObject }

    fun clearReminders() {
        reminders().forEach { call("DELETE", "/notifications/reminders/${it.id}", token()) }
    }

    fun deletionScheduledFor(): String? =
        call("GET", "/users/me", token())
            .jsonObject["deletionScheduledFor"]
            ?.takeUnless { it == JsonNull }
            ?.jsonPrimitive
            ?.content

    fun clearDeletionRequest() {
        if (deletionScheduledFor() != null) call("DELETE", "/account/deletion", token())
    }

    fun seedCompletedSession(): String {
        val now = Clock.System.now()
        val set =
            buildJsonObject {
                put("setIndex", 0)
                put("setType", "WORKING")
                put("reps", 8)
                put("weightKg", 60)
                put("completed", true)
            }
        val exercise =
            buildJsonObject {
                put("customName", "Export fixture press")
                put("orderIndex", 0)
                put("kind", "STRENGTH")
                put("sets", JsonArray(listOf(set)))
            }
        val session =
            buildJsonObject {
                put("performedOn", LocalDate.now().toString())
                put("status", "COMPLETED")
                put("startedAt", (now - 15.minutes).toString())
                put("completedAt", now.toString())
                put("exercises", JsonArray(listOf(exercise)))
            }
        return call("POST", "/workout-sessions", token(), session).jsonObject.id
    }

    fun catalogueExerciseId(name: String): String {
        val url = "$apiBase/exercises".toHttpUrl().newBuilder().addQueryParameter("q", name).build()
        val exercise =
            call("GET", "/exercises?${url.encodedQuery}", token())
                .items()
                .singleOrNull { it.name == name && it["source"]?.jsonPrimitive?.content == "FREE_EXERCISE_DB" }
        return checkNotNull(exercise) { "Expected one free-exercise-db catalogue entry named $name" }.id
    }

    @OptIn(ExperimentalUuidApi::class)
    fun seedWeight(
        day: String,
        weightKg: Double,
    ) {
        call(
            "POST",
            "/body-measurements",
            token(),
            buildJsonObject {
                put("id", Uuid.generateV7().toString())
                put("measuredOn", day)
                put("weightKg", weightKg)
            },
        )
    }

    fun renamePlace(
        place: JsonObject,
        name: String,
    ) {
        val version = place["version"]!!.jsonPrimitive.content
        call("PATCH", "/places/${place.id}", token(), buildJsonObject { put("name", name) }, ifMatch = version)
    }

    /** A routine on the server, as the PWA would create it; [exercises] are `RoutineExerciseFields`. */
    @OptIn(ExperimentalUuidApi::class)
    fun createRoutine(
        name: String,
        exercises: List<JsonObject>,
    ): String {
        val id = Uuid.generateV7().toString()
        val body =
            buildJsonObject {
                put("id", id)
                put("name", name)
                put("exercises", JsonArray(exercises))
            }
        call("POST", "/routines", token(), body)
        return id
    }

    fun routine(
        id: String,
        asRecipient: Boolean = false,
    ): JsonObject = call("GET", "/routines/$id", token(asRecipient)).jsonObject

    /** The phone's live routine, including a new routine that has yet to leave the outbox. */
    fun localRoutine(name: String): JsonObject? =
        runBlocking {
            container.db
                .mirror()
                .observe("ROUTINE")
                .first()
                .map { Json.parseToJsonElement(it.data).jsonObject }
                .singleOrNull { it.name == name }
        }

    fun pendingRoutine(id: String): JsonObject? =
        runBlocking { OutboxRepository(container.db).pendingFor("ROUTINE", id)?.payload as? JsonObject }

    /** The bootstrap admin invites the recipient once, as in the web journeys. */
    fun ensureRecipient() {
        require(email != recipientEmail) { "The share journey requires two distinct accounts" }
        if (login(recipientEmail, recipientPassword).use { it.isSuccessful }) return
        inviteAccount(recipientEmail, recipientPassword, "Journey recipient")
    }

    private fun inviteAccount(
        email: String,
        password: String,
        name: String,
    ) {
        val invitation =
            call(
                "POST",
                "/invites",
                token(email = adminEmail),
                buildJsonObject {
                    put("email", email)
                    put("expiresInDays", 1)
                },
            )
        register(
            email,
            password,
            invitation.jsonObject["code"]!!.jsonPrimitive.content,
            name,
        )
    }

    /** Deliver a debug-host VIEW intent directly, since debug builds skip domain verification. */
    fun openShareLink(
        scenario: ActivityScenario<MainActivity>,
        routineId: String,
    ) {
        val link =
            call(
                "POST",
                "/routines/$routineId/shares",
                token(),
                buildJsonObject {
                    put(
                        "link",
                        buildJsonObject {
                            put("reusable", false)
                            put("expiresInDays", 1)
                        },
                    )
                },
            ).jsonObject["url"]!!.jsonPrimitive.content
        val intent =
            Intent(Intent.ACTION_VIEW, "https://${apiBase.host}$link".toUri())
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setClass(app, MainActivity::class.java)
        scenario.onActivity { it.startActivity(intent) }
    }

    /** No session left open by an earlier run: Today would ask before starting another. */
    fun discardOpenSessions() {
        val token = token()
        call("GET", "/workout-sessions?status=DRAFT&limit=100", token).items().forEach {
            call("DELETE", "/workout-sessions/${it.id}", token, ifMatch = it.version)
        }
    }

    /** The server's copy of the session started from [routineId]; null until one arrives. */
    fun sessionFrom(routineId: String): JsonObject? {
        val token = token()
        return call("GET", "/workout-sessions?routineId=$routineId", token)
            .items()
            .firstOrNull()
            ?.let { call("GET", "/workout-sessions/${it.id}", token).jsonObject }
    }

    /** Another device replaces the session the way the PWA saves one, against the version it read. */
    fun replaceSession(session: JsonObject) {
        val body = JsonObject(session.filterKeys { it in REPLACE_SESSION_FIELDS })
        call("PUT", "/workout-sessions/${session.id}", token(), body, ifMatch = session.version)
    }

    /** Writes the phone has not sent yet. */
    fun pendingTypes(): List<String> =
        runBlocking {
            container.db
                .outbox()
                .allOrdered()
                .map { it.entityType }
        }

    fun waiting(): Int =
        runBlocking {
            container.db
                .outbox()
                .observeCount()
                .first()
        }

    private fun JsonElement.items() = jsonObject["items"]!!.jsonArray.map { it.jsonObject }

    private fun ensureAccount() {
        if (login(email, password).use { it.isSuccessful }) return
        if (email == adminEmail) {
            register(email, password, invite, "Journey")
        } else {
            if (!login(adminEmail, password).use { it.isSuccessful }) {
                register(adminEmail, password, invite, "Journey")
            }
            inviteAccount(email, password, "Journey $account")
        }
    }

    private fun register(
        email: String,
        password: String,
        invite: String,
        name: String,
    ) {
        val body =
            buildJsonObject {
                put("inviteCode", invite)
                put("displayName", name)
                put("email", email)
                put("password", password)
            }
        call("POST", "/auth/register", token = null, body = body)
    }

    private fun token(
        asRecipient: Boolean = false,
        email: String = this.email,
    ): String =
        login(if (asRecipient) recipientEmail else email, if (asRecipient) recipientPassword else password).use {
            check(it.isSuccessful) { "Journey login answered ${it.code}" }
            Json
                .parseToJsonElement(it.body.string())
                .jsonObject["accessToken"]!!
                .jsonPrimitive.content
        }

    private fun login(
        email: String,
        password: String,
    ) = http
        .newCall(
            Request
                .Builder()
                .url("$apiBase/auth/login")
                .post(
                    buildJsonObject {
                        put("email", email)
                        put("password", password)
                    }.toString().toRequestBody(json),
                ).build(),
        ).execute()

    private fun call(
        method: String,
        path: String,
        token: String?,
        body: JsonObject? = null,
        ifMatch: String? = null,
    ) = http
        .newCall(
            Request
                .Builder()
                .url("$apiBase$path")
                .method(method, body?.toString()?.toRequestBody(json))
                .apply { token?.let { header("Authorization", "Bearer $it") } }
                .apply { ifMatch?.let { header("If-Match", it) } }
                .build(),
        ).execute()
        .use { response ->
            val text = response.body.string()
            check(response.isSuccessful) {
                val details = if (path.endsWith("/shares")) "" else ": $text"
                "$method $path answered ${response.code}$details"
            }
            if (text.isEmpty()) JsonArray(emptyList()) else Json.parseToJsonElement(text)
        }
}

/** `ReplaceSessionRequest`'s fields; the response's own (`id`, `version`, …) stay out of the body. */
private val REPLACE_SESSION_FIELDS =
    setOf(
        "performedOn",
        "placeId",
        "status",
        "startedAt",
        "completedAt",
        "durationSeconds",
        "perceivedEffort",
        "note",
        "clientUpdatedAt",
        "exercises",
        "reopenedAt",
    )

/** A strength exercise of a routine, named rather than picked from the catalogue. */
fun strength(
    name: String,
    orderIndex: Int,
    sets: Int,
    reps: Int,
    weightKg: Double,
    restSeconds: Int? = null,
) = buildJsonObject {
    put("customName", name)
    put("orderIndex", orderIndex)
    put("kind", "STRENGTH")
    put("targetSets", sets)
    put("targetReps", "$reps")
    put("targetWeightKg", weightKg)
    restSeconds?.let { put("targetRestSeconds", it) }
}

val JsonObject.exercises: List<JsonObject>
    get() = this["exercises"]!!.jsonArray.map { it.jsonObject }

/** A session's sets in order, per exercise in order. */
val JsonObject.sets: List<List<JsonObject>>
    get() =
        exercises
            .sortedBy { it["orderIndex"]!!.jsonPrimitive.int }
            .map { e -> e["sets"]!!.jsonArray.map { it.jsonObject }.sortedBy { it["setIndex"]!!.jsonPrimitive.int } }

val JsonObject.id: String get() = this["id"]!!.jsonPrimitive.content
val JsonObject.version: String get() = this["version"]!!.jsonPrimitive.content
val JsonObject.name: String get() = this["name"]!!.jsonPrimitive.content

@OptIn(ExperimentalTestApi::class)
fun ComposeTestRule.awaitText(label: String): SemanticsNodeInteraction {
    val matcher = hasText(label)
    waitUntilAtLeastOneExists(matcher, JOURNEY_TIMEOUT)
    return onNode(matcher)
}
