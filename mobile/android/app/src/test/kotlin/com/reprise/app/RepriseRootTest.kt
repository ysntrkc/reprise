package com.reprise.app

import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.data.sync.SyncScheduler
import com.reprise.app.session.today.ACTION_EMPTY_SESSION
import com.reprise.app.stats.StatsCache
import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.fakes.RoboCursor
import org.robolectric.shadows.ShadowBuild
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The whole app below the Activity: which side of sign-in it shows, and when sync is scheduled. */
@RunWith(RobolectricTestRunner::class)
class RepriseRootTest {
    @get:Rule val compose = createComposeRule()
    private val context = RuntimeEnvironment.getApplication()
    private val baseUrl = "https://reprise.test/api/v1"
    private val resumePreview = CountDownLatch(1)
    private val paths = CopyOnWriteArrayList<String>()
    private val answers = mutableMapOf<String, MutableList<MockResponse>>()
    private val db = inMemoryDb()
    private val tokens = MemoryTokenStore()
    private val online = MutableStateFlow(true)
    private lateinit var workManager: WorkManager
    private lateinit var container: AppContainer

    private val http =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                paths += path
                val answer =
                    synchronized(answers) { answers[path]?.removeFirstOrNull() }
                        ?: MockResponse().setResponseCode(404)
                if (answer.socketPolicy == SocketPolicy.NO_RESPONSE) {
                    resumePreview.await(10, TimeUnit.SECONDS)
                }
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(answer.status.split(' ')[1].toInt())
                    .message("Test response")
                    .headers(answer.headers)
                    .body((answer.getBody()?.readUtf8() ?: "").toResponseBody())
                    .build()
            }.build()

    @Before
    fun setUp() {
        // The background-limits hint is for the Xiaomi family; the container reads this when built.
        ShadowBuild.setManufacturer("Xiaomi")
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        container =
            AppContainer(
                context = context,
                db = db,
                tokens = tokens,
                baseUrl = baseUrl,
                http = http,
                cacheDir = context.cacheDir,
                workManager = workManager,
                online = online,
            )
    }

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
        db.close()
        resumePreview.countDown()
    }

    private fun answer(
        path: String,
        response: MockResponse,
    ) {
        synchronized(answers) { answers.getOrPut("/api/v1$path") { mutableListOf() } += response }
    }

    private fun pair(id: String = "u1") =
        MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody(
                """{"accessToken":"a","refreshToken":"r","expiresIn":900,"user":{"id":"$id","email":"sam@example.com","displayName":"Sam"}}""",
            )

    private fun signedIn() =
        runBlocking {
            tokens.write(StoredTokens("a0", "r0"))
            db.meta().put(MetaEntity(key = SYNC_META_KEY, lastUserId = "u1", userEmail = "sam@example.com"))
        }

    private lateinit var dispatcher: OnBackPressedDispatcher
    private lateinit var activity: Activity

    private fun show() =
        compose.setContent {
            activity = checkNotNull(LocalActivity.current)
            dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            RepriseRoot(container, versionName = "0.1.0")
        }

    private fun state(name: String) =
        workManager
            .getWorkInfosForUniqueWork(name)
            .get()
            .singleOrNull()
            ?.state

    private fun button(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))

    private fun tab(label: String) =
        compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun awaitTrain() = compose.awaitText("Empty session")

    private fun openSettings() {
        awaitTrain()
        tab("Settings").performClick()
        compose.awaitText("WEIGHTS IN")
    }

    @Test
    @Suppress("DEPRECATION") // ShadowContentResolver's cursor fixture for this document URI.
    fun should_hideTheTabsOnlyWhileMappingColumns_when_aGenericImportNeedsAMap() {
        // Given
        signedIn()
        val uri = Uri.parse("content://reprise.test/training.csv")
        shadowOf(context.contentResolver).apply {
            registerInputStreamSupplier(uri) { "Lift\nSquat\n".byteInputStream() }
            setCursor(
                uri,
                RoboCursor().apply {
                    setColumnNames(listOf(OpenableColumns.DISPLAY_NAME))
                    setResults(arrayOf(arrayOf<Any>("training.csv")))
                },
            )
        }
        answer(
            "/import/sessions",
            MockResponse().setBody(
                """{"profile":"GENERIC","needsColumnMap":true,"columns":[{"header":"Lift","samples":["Squat"],"mappedColumn":null}]}""",
            ),
        )
        show()
        openSettings()
        compose.onNodeWithText("Export and import").performScrollTo().performClick()
        tab("Settings").assertIsSelected()

        // When
        compose.onNodeWithText("Choose a history file").performScrollTo().performClick()
        compose.runOnIdle {
            val screen = shadowOf(activity)
            screen.receiveResult(screen.nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(uri))
        }

        // Then
        compose.awaitText("Map CSV columns")
        tab("Settings").assertDoesNotExist()
        compose.onNodeWithText("Choose another file").performScrollTo().performClick()
        tab("Settings").assertIsSelected()
    }

    @Test
    fun should_showAndCancelDeletion_when_scheduledFromSettings() {
        // Given
        signedIn()
        answer(
            "/account/deletion",
            MockResponse().setResponseCode(403).setBody("""{"detail":"Current password is incorrect"}"""),
        )
        answer("/account/deletion", MockResponse().setBody("""{"deletionScheduledFor":"2026-12-25T12:00:00Z"}"""))
        answer("/account/deletion", MockResponse().setResponseCode(204))
        show()
        openSettings()
        compose.onNodeWithText("Export and import").performScrollTo().performClick()
        compose.awaitText("Download history")
        compose.onNodeWithContentDescription("Back to Settings").performClick()
        compose.onNodeWithText("Your data and account").performScrollTo().performClick()
        compose.awaitText("Download all my data")
        online.value = false
        compose.awaitText("Requesting deletion needs a connection")
        compose.onNodeWithText("Exporting and importing need a connection").assertExists()
        compose.onNodeWithText("Download all my data").assertIsNotEnabled()
        compose.onNodeWithText("Delete my account").assertIsNotEnabled()
        online.value = true
        compose.await {
            compose
                .onAllNodes(
                    hasText("Requesting deletion needs a connection"),
                ).fetchSemanticsNodes()
                .isEmpty()
        }

        // When
        val password = compose.onNode(hasSetTextAction())
        val delete = compose.onNodeWithText("Delete my account")
        val showPassword = compose.onNodeWithContentDescription("Show password")
        showPassword.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithContentDescription("Hide password").performClick()
        password.performTextInput("wrong")
        delete.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitText("Current password is incorrect")
        delete.assertIsNotEnabled()
        password.performTextInput("correct")
        delete.performClick()

        // Then
        val warning = "Your account will be deleted on 25 Dec 2026."
        compose.awaitText(warning)
        for (name in listOf("Train", "History", "Exercises", "Stats", "Settings")) {
            tab(name).performClick()
            tab(name).assertIsSelected()
            compose.onNodeWithText(warning).assertExists()
        }
        online.value = false
        compose.onNodeWithText("Cancel deletion").assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitText("Cancelling deletion needs a connection")
        assertEquals(2, paths.count { it == "/api/v1/account/deletion" })
        online.value = true
        compose.onNodeWithText("Cancel deletion").performClick()
        compose.await { container.units.deletionScheduledFor.value == null }
        compose.onNodeWithText(warning).assertDoesNotExist()
        assertEquals(3, paths.count { it == "/api/v1/account/deletion" })
    }

    @Test
    fun should_keepThePullSuccessful_when_theReminderGetThrows() =
        runBlocking {
            // Given
            signedIn()
            answer(
                "/sync/pull",
                MockResponse().setBody(
                    """{"changes":[],"deletions":[],"nextCursor":"c1","hasMore":false,"serverTime":"2026-11-25T12:00:00Z"}""",
                ),
            )
            val reminderPath = "/api/v1/notifications/reminders"
            answer("/notifications/reminders", MockResponse().setResponseCode(403))

            // When
            val outcome = container.engine.run()

            // Then
            assertEquals(0, outcome!!.pulled)
            assertNull(db.meta().get(SYNC_META_KEY)!!.lastSyncError)
            assertEquals(1, paths.count { it == reminderPath })
            assertTrue(paths.indexOf(reminderPath) > paths.indexOf("/api/v1/sync/pull"))
        }

    @Test
    fun should_returnToToday_when_aReminderIsTappedFromAnotherTab() {
        // Given
        signedIn()
        show()
        openSettings()

        // When
        container.openFrom(Intent("com.reprise.app.OPEN_TODAY"))

        // Then
        awaitTrain()
        tab("Train").assertIsSelected()
    }

    @Test
    fun should_cancelTheReminderAlarmAndWipeItsPrefs_when_signingOut() =
        runBlocking {
            // Given
            signedIn()
            container.prefs.setReminderNotify(true)
            container.reminderScheduler.onScheduleRead(
                ReminderResponse("r1", listOf(1), "18:00", "Europe/Istanbul", true),
            )
            val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
            assertEquals(1, alarms.scheduledAlarms.size)

            // When
            container.auth.signOut()

            // Then
            assertTrue(alarms.scheduledAlarms.isEmpty())
            assertNull(db.prefs().observe("reminderSchedule").first())
            assertNull(db.prefs().observe("reminderNotify").first())
        }

    @Test
    fun should_openSignIn_when_noAccountIsStored() {
        // Given / When
        show()

        // Then
        compose.awaitText("Your training, on this phone, even without signal.")
        assertEquals(null, state(SyncScheduler.PERIODIC))
    }

    @Test
    fun should_openTrainAndSync_when_anAccountIsStored() {
        // Given
        signedIn()

        // When
        show()

        // Then: sync runs on start and every 15 minutes
        awaitTrain()
        tab("Train").assertIsSelected()
        assertEquals(WorkInfo.State.ENQUEUED, state(SyncScheduler.PERIODIC))
        assertTrue(state(SyncScheduler.NOW) != null)
    }

    @Test
    fun should_openStatsAndShowFiveTabsInOrder_when_signedIn() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()

        // When
        tab("Train").assertIsSelected()
        tab("History").assertIsNotSelected()
        tab("Exercises").assertIsNotSelected()
        tab("Stats").assertIsNotSelected()
        tab("Settings").assertIsNotSelected()
        val tabs = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        assertEquals(
            listOf("Train", "History", "Exercises", "Stats", "Settings"),
            tabs.fetchSemanticsNodes().sortedBy { it.boundsInRoot.left }.map {
                it.config
                    .getOrNull(SemanticsProperties.Text)
                    ?.single()
                    ?.text
            },
        )
        tab("Stats").performClick()

        // Then
        compose.awaitText("Stats need a connection.")
        tab("Stats").assertIsSelected()
    }

    @Test
    fun should_pushTheDiaryAndKeepTheStatsTabVisible_when_offline() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        tab("Stats").performClick()
        compose.awaitText("Pain and niggles · private")

        // When
        compose.onNodeWithText("Symptom diary").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.awaitText("No symptoms recorded yet.")
        tab("Stats").assertIsSelected()
        compose.onNodeWithContentDescription("Back to Stats").performClick()
        compose.awaitText("Pain and niggles · private")
        assertFalse(paths.any { "symptom" in it })
    }

    @Test
    fun should_openTheFullScreenEditorAndReturnToTheDiary_when_offline() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        tab("Stats").performClick()
        compose.awaitText("Pain and niggles · private")
        compose.onNodeWithText("Symptom diary").performClick()

        // When
        compose.onNodeWithContentDescription("Add symptom").performClick()

        // Then
        compose.awaitText("Save symptom")
        tab("Stats").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to symptom diary").performClick()
        compose.awaitText("No symptoms recorded yet.")
        tab("Stats").assertIsSelected()
    }

    @Test
    fun should_addAndEditASymptom_when_offline() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        tab("Stats").performClick()
        compose.awaitText("Pain and niggles · private")
        compose.onNodeWithText("Symptom diary").performClick()
        compose.onNodeWithContentDescription("Add symptom").performClick()
        compose.awaitText("Save symptom")
        compose.onNodeWithContentDescription("Body region").performClick()
        compose.onNode(hasText("Head") and hasAnyAncestor(hasTestTag("diary-filter-options"))).performClick()
        compose.onNodeWithText("Save symptom").performClick()
        compose.awaitText("Severity 0/10")

        // When
        compose.onNodeWithContentDescription("More for Head", substring = true).performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit symptom")
        tab("Stats").assertDoesNotExist()
        compose.awaitText("Save symptom")
        compose.onNodeWithContentDescription("Raise severity").performClick()
        compose.onNodeWithText("Save symptom").performClick()

        // Then
        compose.awaitText("Severity 1/10")
        tab("Stats").assertIsSelected()
        val queued = runBlocking { db.outbox().allOrdered().single() }
        assertEquals("SYMPTOM_ENTRY", queued.entityType)
        assertTrue(paths.none { "symptom" in it })
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun should_openRecoveryFromTrain_when_aRecentSessionIsMirroredOffline() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        compose.onNodeWithText("Recovery map").assertDoesNotExist()

        // When: a completed session arrives in the local mirror while Train is open.
        val completed = container.clock() - 2.hours
        val day = completed.toString().take(10)
        runBlocking {
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "WORKOUT_SESSION",
                        "completed",
                        completed.toString(),
                        null,
                        """{"status":"COMPLETED","performedOn":"$day","completedAt":"$completed","exercises":[]}""",
                    ),
                ),
            )
        }
        compose.awaitText("Recovery map")
        compose
            .onNodeWithText("Recovery map")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Then
        compose.awaitText("Muscles")
        compose.onNodeWithText("Abdominals").assertExists()
        tab("Stats").assertIsSelected()
        compose.onNodeWithContentDescription("Back to Stats").performClick()
        compose.awaitText("See which muscles are ready to train.")
        compose.onNodeWithText("Recovery").assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitText("Muscles")
        assertFalse(paths.any { "recovery" in it })
    }

    @Test
    fun should_showTheBackgroundLimitsHintOnTrainAndHideItForGood_when_notNowIsTapped() {
        // Given: background work was seen running late
        signedIn()
        runBlocking { container.prefs.setBackgroundThrottled() }
        online.value = false
        show()
        awaitTrain()

        // When
        compose.awaitText("Background limits are holding Reprise back")
        compose.onNodeWithText("Not now").performScrollTo().performClick()

        // Then: the write goes through Room, so the card leaves a moment later
        compose.await {
            compose.onAllNodes(hasText("Background limits are holding Reprise back")).fetchSemanticsNodes().isEmpty()
        }
        assertTrue(runBlocking { container.prefs.backgroundHintDismissed.first() })
    }

    @Test
    fun should_openThePhoneSettingsAndKeepTheHint_when_openSettingsIsTapped() {
        // Given
        signedIn()
        runBlocking { container.prefs.setBackgroundThrottled() }
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            ResolveInfo().apply { activityInfo = ActivityInfo().apply { name = "Target" } },
        )
        online.value = false
        show()
        awaitTrain()
        compose.awaitText("Background limits are holding Reprise back")

        // When
        compose.onNodeWithText("Open settings").performScrollTo().performClick()

        // Then: the user may come back and tap again; only "Not now" hides it
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(context).nextStartedActivity.action)
        compose.onNodeWithText("Background limits are holding Reprise back").assertExists()
    }

    @Test
    fun should_openMeasurementsAndStayOnStats_when_offline() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        tab("Stats").performClick()
        compose.awaitText("Body measurements")

        // When
        compose.onNodeWithText("Body measurements").performClick()

        // Then
        compose.awaitText("Measurements need a connection.")
        tab("Stats").assertIsSelected()
        assertFalse(paths.any { it.startsWith("/api/v1/body-measurements") })
    }

    @Test
    fun should_openTheExerciseDestinationAndReturnToStats_when_aRecordIsTapped() {
        // Given: a completed session with its personal record and series.
        signedIn()
        val exercise = "00000000-0000-7000-8000-000000000501"
        val session = "00000000-0000-7000-8000-000000000502"
        val records = """{"items":[{"exerciseId":"$exercise","exerciseName":"Bench press","recordType":"MAX_WEIGHT",
            "achievedOn":"2026-11-17","value":90,"unit":"kg","sessionId":"$session"}]}"""
        repeat(5) { answer("/analytics/personal-records", MockResponse().setBody(records)) }
        listOf(5.8, 5.9, 5.9, 5.9).forEach { change ->
            answer(
                "/analytics/progression",
                MockResponse().setBody(
                    """{"exerciseId":"$exercise","exerciseName":"Bench press","metric":"TOP_SET_WEIGHT","unit":"kg",
                       "points":[{"date":"2026-10-27","value":85,"sessionId":"$exercise"},
                                 {"date":"2026-11-17","value":90,"sessionId":"$session","changePercent":$change}]}""",
                ),
            )
        }
        val draft =
            com.reprise.app.session.screen
                .session(status = SessionStatus.COMPLETED)
                .copy(performedOn = "2026-11-17", completedAt = "2026-11-17T16:00:00Z")
        runBlocking {
            container.prefs.setNotificationsAsked()
            val data =
                kotlinx.serialization.json.JsonObject(
                    com.reprise.core.session
                        .encodeSession(draft) +
                        ("version" to kotlinx.serialization.json.JsonPrimitive(1)),
                )
            db.mirror().upsert(
                listOf(
                    com.reprise.app.data.db.MirrorEntity(
                        "WORKOUT_SESSION",
                        session,
                        "2026-11-17T16:00:00Z",
                        null,
                        data.toString(),
                    ),
                ),
            )
        }
        show()
        awaitTrain()
        tab("Stats").performClick()
        compose.awaitText("Bench press")

        // When: open the series, choose a range and select the older point from the chart.
        compose.onNodeWithText("Bench press").performClick()
        compose.awaitText("Sessions")
        tab("Stats").assertIsSelected()
        compose.onNodeWithText("1Y").performClick()
        compose.awaitText("17 Nov 2026 · +5.9 %")
        val chart = compose.onNodeWithContentDescription("Top set over 2 sessions, from 85 kg to 90 kg")
        val action =
            chart.fetchSemanticsNode().config[SemanticsActions.CustomActions].single {
                it.label ==
                    "Previous point"
            }
        compose.runOnIdle { assertTrue(action.action()) }
        compose.awaitText("27 Oct 2026")

        // Then: both kinds of row open the existing History detail, and back preserves the selection.
        compose
            .onNode(hasText("17 Nov 2026") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
            .performScrollTo()
            .performClick()
        compose.awaitText("Delete session")
        compose.onNodeWithContentDescription("Back to History").performClick()
        compose.awaitText("Sessions")
        compose.onNodeWithText("1Y").assertIsSelected()
        compose
            .onNode(hasText("27 Oct 2026") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assertExists()
        compose.onNodeWithText("Top weight").performScrollTo().performClick()
        compose.awaitText("Delete session")
        compose.onNodeWithContentDescription("Back to History").performClick()
        compose.awaitText("Records")
        compose.onNodeWithContentDescription("Back to Stats").performClick()
        compose.awaitText("Bench press")
    }

    @Test
    fun should_openProgressAndReturnToDetail_when_aCustomExerciseHasNoLocalHistoryAndIsOffline() {
        // Given: a custom exercise without any logged sets on this device.
        signedIn()
        online.value = false
        val id = "00000000-0000-7000-8000-000000000505"
        runBlocking {
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "EXERCISE",
                        id,
                        "2026-11-17T16:00:00Z",
                        null,
                        """{"name":"Landmine press","ownerId":"u1","defaultKind":"STRENGTH","version":1}""",
                    ),
                ),
            )
        }
        answer(
            "/analytics/personal-records",
            MockResponse().setBody(
                """{"items":[{"exerciseId":"$id","exerciseName":"Landmine press","recordType":"MAX_WEIGHT",
                   "achievedOn":"2026-11-17","value":90,"unit":"kg","sessionId":"session-1"},
                  {"exerciseId":"$id","exerciseName":"Landmine press","recordType":"MAX_VOLUME",
                   "achievedOn":"2026-11-17","value":450,"unit":"kg","sessionId":"session-1"}]}""",
            ),
        )
        answer(
            "/analytics/progression",
            MockResponse().setBody(
                """{"exerciseId":"$id","exerciseName":"Landmine press","metric":"TOP_SET_WEIGHT","unit":"kg","points":[]}""",
            ),
        )
        show()
        awaitTrain()
        tab("Exercises").performClick()
        compose.awaitText("Landmine press")
        compose.onNodeWithText("Landmine press").performScrollTo().performClick()
        compose.awaitText("Logged as")
        compose.onNodeWithText("YOUR LAST TIME").assertDoesNotExist()

        // When: the visible text names the button and TalkBack has a labelled action.
        val progress = compose.onNodeWithText("Progress")
        progress
            .performScrollTo()
            .assertIsEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(48.dp)
        assertEquals("Open exercise stats", progress.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        progress.performClick()

        // Then: Stats handles offline and loads the selected exercise with its defaults on reconnect.
        compose.awaitText("Stats need a connection.")
        tab("Exercises").assertIsSelected()
        tab("Stats").assertIsNotSelected()
        assertFalse(paths.any { it.startsWith("/api/v1/analytics/") })
        online.value = true
        compose.awaitText("Records")
        compose.onNodeWithText("Landmine press").assertExists()
        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("Top set").assertIsSelected()
        compose.onNodeWithContentDescription("Back to Stats").performClick()
        compose.awaitText("Logged as")
        compose.onNodeWithText("Progress").assertExists()
    }

    @Test
    fun should_openTrainAndStartSyncing_when_signInSucceeds() {
        // Given
        answer("/auth/login", pair())
        show()
        compose.awaitText("Your training, on this phone, even without signal.")

        // When
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("sam@example.com")
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("correct horse battery")
        button("Sign in").performClick()

        // Then
        openSettings()
        compose.onNodeWithText("S").assertExists()
        assertEquals(WorkInfo.State.ENQUEUED, state(SyncScheduler.PERIODIC))
    }

    @Test
    fun should_returnToSignInAndStopSyncing_when_signedOut() {
        // Given
        signedIn()
        answer("/auth/logout", MockResponse().setResponseCode(204))
        holdStatsAndMeasurements()
        show()
        openSettings()

        // When
        compose.onNodeWithText("Sign out").performScrollTo().performClick()

        // Then
        compose.awaitText("Your training, on this phone, even without signal.")
        assertEquals(WorkInfo.State.CANCELLED, state(SyncScheduler.PERIODIC))
        assertEquals(null, runBlocking { tokens.read() })
        assertNoHeldAnswers()
    }

    @Test
    fun should_returnToSignIn_when_theServerEndsTheSession() {
        // Given: the refresh token is refused
        signedIn()
        answer("/sync/pull", MockResponse().setResponseCode(401))
        answer("/auth/refresh", MockResponse().setResponseCode(401))
        holdStatsAndMeasurements()
        show()
        awaitTrain()

        // When
        runCatching { runBlocking { container.api.request("GET", "/sync/pull") } }

        // Then: the data stays, so the same user signing in again keeps their queued sets
        compose.awaitText("Your training, on this phone, even without signal.")
        assertEquals("u1", runBlocking { db.meta().get(SYNC_META_KEY) }!!.lastUserId)
        assertNoHeldAnswers()
    }

    private fun holdStatsAndMeasurements() {
        container.statsCache.put(StatsCache.recordsKey(), "stats")
        container.statsCache.put(StatsCache.MEASUREMENT_LIST_KEY, "measurements")
    }

    private fun assertNoHeldAnswers() {
        assertEquals(null, container.statsCache.get<String>(StatsCache.recordsKey()))
        assertEquals(null, container.statsCache.get<String>(StatsCache.MEASUREMENT_LIST_KEY))
    }

    @Test
    fun should_showTheSnackbarBackInSettings_when_thePasswordIsChanged() {
        // Given
        signedIn()
        answer("/users/me/password", MockResponse().setResponseCode(204))
        answer("/auth/login", pair())
        show()
        openSettings()

        // When
        compose.onNodeWithText("Change password").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Current password")).performTextInput("old password")
        compose.onNode(hasSetTextAction() and hasText("New password")).performTextInput("a brand new password")
        button("Change password").performClick()

        // Then: back in Settings, still signed in
        compose.awaitText("Password changed. Other devices will need to sign in again.")
        compose.onNodeWithText("WEIGHTS IN").assertExists()
        tab("Settings").assertIsSelected()
        compose.await { paths.contains("/api/v1/auth/login") }
    }

    @Test
    fun should_syncOnReconnect_when_theNetworkReturns() {
        // Given
        signedIn()
        online.value = false
        show()
        awaitTrain()
        workManager.cancelUniqueWork(SyncScheduler.NOW).result.get()

        // When
        online.value = true

        // Then
        compose.await { state(SyncScheduler.NOW).let { it != null && it != WorkInfo.State.CANCELLED } }
    }

    @Test
    fun should_openAFreshForm_when_changePasswordIsOpenedAgain() {
        // Given: an earlier attempt was refused
        signedIn()
        answer(
            "/users/me/password",
            MockResponse().setResponseCode(403).setBody("""{"status":403,"title":"t","detail":"d","traceId":"x"}"""),
        )
        show()
        openSettings()
        compose.onNodeWithText("Change password").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Current password")).performTextInput("wrong password")
        compose.onNode(hasSetTextAction() and hasText("New password")).performTextInput("a brand new password")
        button("Change password").performClick()
        compose.awaitText("Current password is not right")

        // When
        compose.onNodeWithContentDescription("Back").performClick()
        compose.awaitText("WEIGHTS IN")
        compose.onNodeWithText("Change password").performScrollTo().performClick()

        // Then: that error is not this attempt's
        compose.awaitText("You need your current password. The new one needs at least 12 characters.")
        compose.onNodeWithText("Current password is not right").assertDoesNotExist()
    }

    @Test
    fun should_openTheConflictSheetOverTrain_when_aConflictWaits() {
        // Given
        signedIn()
        runBlocking {
            db.conflicts().put(
                com.reprise.app.data.db.ConflictEntity(
                    "ROUTINE",
                    "r1",
                    "VERSION_MISMATCH",
                    "UPSERT",
                    5,
                    """{"name":"Legs"}""",
                    """{"name":"Legs, heavy"}""",
                    "2026-11-11T19:00:00Z",
                ),
            )
        }

        // When
        show()

        // Then
        compose.awaitText("This routine changed in two places.")
    }

    @Test
    fun should_showTheRefusedChangeOverTrain_when_aDeadLetterIsOnRecord() {
        // Given
        signedIn()
        runBlocking {
            db.deadLetters().insert(
                com.reprise.app.data.db.DeadLetterEntity(
                    0,
                    "WORKOUT_SESSION",
                    "s1",
                    "MALFORMED",
                    "Refused for good.",
                    "2026-11-15T10:00:00Z",
                ),
            )
        }

        // When
        show()

        // Then
        compose.awaitText("1 change could not be saved to the server.")
        compose.onNodeWithText("Refused for good.").assertExists()
    }

    private fun withUpdates(status: com.reprise.app.update.UpdateStatus) {
        container =
            AppContainer(
                context = context,
                db = db,
                tokens = tokens,
                baseUrl = baseUrl,
                http = http,
                cacheDir = context.cacheDir,
                workManager = workManager,
                online = online,
                updates =
                    Updates(
                        check = { status },
                        download = { _, directory -> directory },
                        installer =
                            object : com.reprise.app.update.Installer {
                                override fun canInstall() = true

                                override fun openInstallSettings() {}

                                override suspend fun install(apk: java.io.File) {}
                            },
                        directory = context.cacheDir,
                    ),
            )
    }

    @Test
    fun should_offerTheUpdateOnStart_when_aNewerReleaseIsKnown() {
        // Given: before sign-in too
        withUpdates(
            com.reprise.app.update.UpdateStatus.Available(
                com.reprise.app.update
                    .Release("0.2.0", "", "https://example.invalid/a.apk", 1, "a".repeat(64)),
            ),
        )

        // When
        show()

        // Then
        compose.awaitText("Version 0.2.0 is ready")
    }

    @Test
    fun should_sayUpToDateInSettings_when_theCheckFoundNothingNewer() {
        // Given
        signedIn()
        withUpdates(com.reprise.app.update.UpdateStatus.UpToDate)

        // When
        show()
        openSettings()

        // Then
        compose.awaitText("Version 0.1.0 · up to date · check again")
    }

    @Test
    fun should_openEachTab_when_itIsTapped() {
        // Given
        signedIn()
        show()
        awaitTrain()

        // When / Then
        tab("History").performClick()
        compose.await { runCatching { tab("History").assertIsSelected() }.isSuccess }
        compose.onNodeWithText("Empty session").assertDoesNotExist()
        tab("Settings").performClick()
        compose.awaitText("WEIGHTS IN")
        tab("Train").performClick()
        awaitTrain()
        compose.onNodeWithText("WEIGHTS IN").assertDoesNotExist()
    }

    @Test
    fun should_hideTheTabs_when_changePasswordIsOpen() {
        // Given
        signedIn()
        show()
        openSettings()

        // When
        compose.onNodeWithText("Change password").performScrollTo().performClick()
        compose.awaitText("You need your current password. The new one needs at least 12 characters.")

        // Then
        tab("Train").assertDoesNotExist()

        // When: back returns to Settings with the bar
        compose.onNodeWithContentDescription("Back").performClick()

        // Then
        compose.awaitText("WEIGHTS IN")
        tab("Settings").assertIsSelected()
    }

    @Test
    fun should_returnToTrain_when_backIsPressedOnAnotherTab() {
        // Given: History, then Settings
        signedIn()
        show()
        awaitTrain()
        tab("History").performClick()
        compose.await { runCatching { tab("History").assertIsSelected() }.isSuccess }
        tab("Settings").performClick()
        compose.awaitText("WEIGHTS IN")

        // When
        compose.runOnIdle { dispatcher.onBackPressed() }

        // Then: Train is the start; back from any other tab goes there, not to the tab before
        awaitTrain()
        tab("Train").assertIsSelected()
    }

    @Test
    fun should_askForASync_when_aSessionIsSaved() {
        // Given: nothing scheduled yet
        assertEquals(null, state(SyncScheduler.NOW))

        // When
        runBlocking {
            container.sessionWrites.create(
                Session("2026-11-14", status = SessionStatus.DRAFT),
                Instant.parse("2026-11-14T10:00:00Z"),
            )
        }

        // Then
        assertTrue(state(SyncScheduler.NOW) != null)
    }

    @Test
    fun should_askForASync_when_aPlaceIsSaved() {
        // Given
        assertEquals(null, state(SyncScheduler.NOW))

        // When
        runBlocking { container.placeWrites.create("Garage", Instant.parse("2026-11-14T10:00:00Z")) }

        // Then
        assertTrue(state(SyncScheduler.NOW) != null)
    }

    @Test
    fun should_openTheSessionWithoutTheTabs_when_anEmptySessionStarts() {
        // Given
        signedIn()
        show()
        awaitTrain()

        // When
        compose.onNodeWithText("Empty session").performClick()
        compose.awaitText("Start session")
        compose.onNodeWithText("Start session").performClick()

        // Then: the first session asks once about notifications, with frame 25's words
        compose.awaitText("Know when rest is over")
        compose
            .onNodeWithText(
                "Reprise shows your session on the lock screen and sounds when a rest ends, even with the phone in " +
                    "your pocket. Android asks next.",
            ).assertExists()
        compose.onNodeWithText("Not now").performClick()
        compose.await { runBlocking { container.prefs.notificationsAsked.first() } }

        // Then: the session screen takes the whole height
        compose.await { compose.onAllNodes(hasText("Start session")).fetchSemanticsNodes().isEmpty() }
        // The dialog closes once the pref's flow reaches it, a frame after the write: wait, then assert.
        compose.await { compose.onAllNodes(hasText("Know when rest is over")).fetchSemanticsNodes().isEmpty() }
        tab("Train").assertDoesNotExist()
        val created = runBlocking { db.mirror().observe("WORKOUT_SESSION").first() }
        assertEquals(1, created.size)

        // When: back returns to Train with the bar
        compose.runOnIdle { dispatcher.onBackPressed() }

        // Then: the open session is now Today's card
        compose.awaitText("Resume")
        tab("Train").assertIsSelected()
    }

    @Test
    fun should_openTheSession_when_aNotificationAsksForIt() {
        // Given: an open session, the ask already answered
        signedIn()
        val id = "00000000-0000-7000-8000-000000000500"
        val draft =
            com.reprise.app.session.screen.session(
                com.reprise.app.session.screen.exercise(
                    1,
                    0,
                    listOf(
                        com.reprise.app.session.screen
                            .set(10, weightKg = 60.0, reps = 5),
                    ),
                    customName = "Front squat",
                ),
            )
        runBlocking {
            container.prefs.setNotificationsAsked()
            val data =
                kotlinx.serialization.json.JsonObject(
                    com.reprise.core.session
                        .encodeSession(draft) +
                        ("version" to kotlinx.serialization.json.JsonPrimitive(1)),
                )
            db.mirror().upsert(
                listOf(
                    com.reprise.app.data.db.MirrorEntity(
                        "WORKOUT_SESSION",
                        id,
                        "2026-11-14T15:00:00Z",
                        null,
                        data.toString(),
                    ),
                ),
            )
        }
        show()
        awaitTrain()

        // When
        container.sessionToOpen.value = id

        // Then
        compose.awaitText("Front squat")
        tab("Train").assertDoesNotExist()
        assertEquals(null, container.sessionToOpen.value)
    }

    @Test
    fun should_openTheSessionAndComeBackToHistory_when_aRowIsTapped() {
        // Given: a completed session
        signedIn()
        val id = "00000000-0000-7000-8000-000000000501"
        val draft =
            com.reprise.app.session.screen
                .session(
                    com.reprise.app.session.screen.exercise(
                        1,
                        0,
                        listOf(
                            com.reprise.app.session.screen
                                .set(10, weightKg = 60.0, reps = 5, completed = true),
                        ),
                        customName = "Front squat",
                    ),
                    status = com.reprise.core.session.SessionStatus.COMPLETED,
                ).copy(completedAt = "2026-11-14T16:00:00Z")
        runBlocking {
            container.prefs.setNotificationsAsked()
            val data =
                kotlinx.serialization.json.JsonObject(
                    com.reprise.core.session
                        .encodeSession(draft) +
                        ("version" to kotlinx.serialization.json.JsonPrimitive(1)),
                )
            db.mirror().upsert(
                listOf(
                    com.reprise.app.data.db.MirrorEntity(
                        "WORKOUT_SESSION",
                        id,
                        "2026-11-14T16:00:00Z",
                        null,
                        data.toString(),
                    ),
                ),
            )
        }
        show()
        awaitTrain()

        // When: History, then the session's row
        tab("History").performClick()
        compose.awaitText("Front squat")
        compose.onNodeWithText("Front squat").performClick()

        // Then: the session, whose back names where it came from
        compose.awaitText("Delete session")
        tab("History").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to History").performClick()
        compose.await { runCatching { tab("History").assertIsSelected() }.isSuccess }
    }

    @Test
    fun should_describeAPlacesRack_when_reachedFromSettings() {
        // Given: one place, nothing described
        signedIn()
        val gym = "00000000-0000-7000-8000-0000000000b1"
        runBlocking {
            db.mirror().upsert(
                listOf(
                    com.reprise.app.data.db.MirrorEntity(
                        "PLACE",
                        gym,
                        "2026-11-14T10:00:00Z",
                        null,
                        """{"name":"Gym","archived":false,"mode":"INFERRED","version":1}""",
                    ),
                ),
            )
        }
        show()
        openSettings()

        // When: Settings, the place, a barbell
        compose.onNodeWithText("Places and equipment").performScrollTo().performClick()
        compose.awaitText("Describe equipment ›")
        tab("Settings").assertDoesNotExist()
        compose.onNodeWithContentDescription("Describe equipment at Gym").performClick()
        compose.awaitText("+ Add barbell")
        compose.onNodeWithText("+ Add barbell").performClick()
        compose.onNodeWithText("Continue in kg").performClick()
        compose.onNodeWithText("Save equipment").performClick()

        // Then: stored as described, and back on the places list
        compose.awaitText("Edit equipment ›")
        val stored = runBlocking { db.mirror().get("PLACE", gym)!!.data }
        assertEquals(true, stored.contains("\"mode\":\"DESCRIBED\""))

        // When: back twice returns to Settings
        compose.onNodeWithContentDescription("Back to Settings").performClick()
        compose.await { runCatching { tab("Settings").assertIsSelected() }.isSuccess }
    }

    @Test
    fun should_pushRemindersAndKeepTheSettingsTabVisible_when_theRowIsTapped() {
        // Given
        signedIn()
        val reminder =
            """[{"id":"r1","daysOfWeek":[1,3,5],"timeOfDay":"18:00","timeZone":"Europe/Istanbul","enabled":true}]"""
        repeat(3) { answer("/notifications/reminders", MockResponse().setBody(reminder)) }
        show()
        openSettings()

        // When
        compose.onNodeWithText("Reminders").performScrollTo().performClick()

        // Then: read on opening, bar still there, back to Settings with the schedule as the row's detail
        compose.awaitText("Weekly reminders")
        tab("Settings").assertIsSelected()
        compose.awaitText("Istanbul time, from your account.")
        compose.onNodeWithContentDescription("Back to Settings").performClick()
        compose.awaitText("WEIGHTS IN")
        compose.awaitText("Mon · Wed · Fri at 18:00")
    }

    @Test
    fun should_showInvitesWithItsPendingCount_when_theProfileSaysAdministrator() {
        // Given
        signedIn()
        answer("/users/me", MockResponse().setBody("""{"role":"ADMIN"}"""))
        answer(
            "/invites",
            MockResponse().setBody("""[{"id":"i1"},{"id":"i2"},{"id":"i3","acceptedAt":"2026-11-01T00:00:00Z"}]"""),
        )
        runBlocking { container.units.refresh() }
        show()

        // When
        openSettings()

        // Then
        compose.awaitText("2 pending")
        compose.onNodeWithText("Invites").performScrollTo().assertExists()
    }

    @Test
    fun should_pushOnlineToolsAndKeepTheSettingsBar_when_openedOffline() {
        // Given
        signedIn()
        answer("/users/me", MockResponse().setBody("""{"role":"ADMIN"}"""))
        runBlocking { container.units.refresh() }
        online.value = false
        show()
        openSettings()

        // When / Then
        val tools =
            listOf(
                "API tokens" to "The token list needs a connection.",
                "AI assistants" to "The list of assistants needs a connection.",
                "Invites" to "The invite list needs a connection.",
            )
        tools.forEach { (name, offlineMessage) ->
            compose.awaitText(name)
            button(name).performScrollTo().performClick()
            compose.awaitText(offlineMessage)
            tab("Settings").assertIsSelected()
            compose.onNodeWithContentDescription("Back to Settings").assertHeightIsAtLeast(48.dp).performClick()
            compose.awaitText("WEIGHTS IN")
        }

        button("API tokens").performScrollTo().performClick()
        compose.awaitText("The token list needs a connection.")
        tab("History").performClick()
        tab("Settings").performClick()
        compose.awaitText("WEIGHTS IN")
        compose.onNodeWithText("The token list needs a connection.").assertDoesNotExist()
    }

    @Test
    fun should_discardTheNewToken_when_theEmptySessionShortcutLeavesSettings() {
        // Given: a one-time secret is visible on the token screen.
        val secret = "test-token-secret"
        signedIn()
        answer("/api-tokens", MockResponse().setBody("[]"))
        answer("/api-tokens", MockResponse().setBody("[]"))
        answer("/api-tokens", MockResponse().setResponseCode(201).setBody("""{"id":"t1","token":"$secret"}"""))
        answer("/api-tokens", MockResponse().setBody("""[{"id":"t1","name":"Gym","scopes":["sessions:read"]}]"""))
        show()
        openSettings()
        compose.awaitText("0 active")
        button("API tokens").performScrollTo().performClick()
        compose.awaitText("No tokens yet.")
        compose.onNodeWithText("Token name").performTextInput("Gym")
        compose.onNodeWithContentDescription("Sessions Read").performScrollTo().performClick()
        compose.onNodeWithText("Create token").performScrollTo().performClick()
        compose.awaitText(secret)

        // When: the shortcut switches to Train without a tab tap.
        container.openFrom(Intent(ACTION_EMPTY_SESSION))
        compose.awaitText("Start session")
        compose.onNodeWithContentDescription("Close sheet").performClick()
        compose.await { compose.onAllNodes(hasText("Start session")).fetchSemanticsNodes().isEmpty() }
        tab("Settings").performClick()

        // Then: the Settings root returns without restoring the secret.
        compose.onNodeWithText(secret).assertDoesNotExist()
        compose.onNodeWithText("WEIGHTS IN").assertExists()
    }

    @Test
    fun should_openTheEmptySessionSheet_when_theShortcutIsUsed() {
        // Given: on History
        signedIn()
        show()
        awaitTrain()
        tab("History").performClick()
        compose.await { runCatching { tab("History").assertIsSelected() }.isSuccess }

        // When: the launcher's Empty session
        container.openFrom(android.content.Intent(ACTION_EMPTY_SESSION))

        // Then: Train, with the empty session's sheet open
        compose.awaitText("Start session")
        tab("Train").assertIsSelected()
        // And the request is spent, so the next use is a change the root sees again
        assertEquals(false, container.startEmpty.value)
    }

    @Test
    fun should_openTheSession_when_theResumeShortcutIsUsed() {
        // Given
        signedIn()
        show()
        awaitTrain()

        // When
        container.openFrom(
            android.content.Intent().putExtra(
                com.reprise.app.session.rest.EXTRA_SESSION,
                "00000000-0000-7000-8000-000000000500",
            ),
        )

        // Then: that session's screen (none is stored here, so it says so)
        compose.awaitText("Session not found.")
        tab("Train").assertDoesNotExist()
    }

    private val shareToken = "a".repeat(43)
    private val linkPath = "/routine-shares/token/$shareToken"
    private val sharedRoutine =
        """{"routineName":"Upper / lower A","description":"Two upper, two lower, one core.",
           "sharedBy":{"displayName":"Alex"},"exercises":[{"name":"Bench press","kind":"STRENGTH",
           "targetSets":4,"targetReps":"6–8","targetRestSeconds":150,"targetWeightKg":80}]}"""

    private fun viewLink(token: String = shareToken) =
        container.openFrom(Intent(Intent.ACTION_VIEW, Uri.parse("https://app.reprise.fyi/share/$token")))

    @Test
    fun should_previewTheLinkAfterSignIn_when_viewedWhileSignedOut() {
        // Given
        answer("/auth/login", pair())
        answer(linkPath, MockResponse().setBody(sharedRoutine))
        viewLink()
        show()
        compose.awaitText("Your training, on this phone, even without signal.")
        assertFalse(paths.any { it.contains(shareToken) })

        // When
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("sam@example.com")
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("correct horse battery")
        button("Sign in").performClick()

        // Then
        compose.awaitText("Upper / lower A")
        compose.onNodeWithText("4 × 6–8 · rest 2:30").assertExists()
        compose.onNodeWithText("80", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Add to my routines").assertExists()
        assertEquals(1, paths.count { it == "/api/v1$linkPath" })
    }

    @Test
    fun should_keepThePendingLinkForSignIn_when_theStoredSessionHasExpired() {
        // Given: the stored refresh token has already been revoked.
        signedIn()
        answer(linkPath, MockResponse().setResponseCode(401))
        answer("/auth/refresh", MockResponse().setResponseCode(401))
        answer("/auth/login", pair())
        answer(linkPath, MockResponse().setBody(sharedRoutine))
        viewLink()
        show()
        compose.awaitText("Your training, on this phone, even without signal.")

        // When
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("sam@example.com")
        compose.onNode(hasSetTextAction() and hasText("Password")).performTextInput("correct horse battery")
        button("Sign in").performClick()

        // Then
        compose.awaitText("Upper / lower A")
        assertEquals(2, paths.count { it == "/api/v1$linkPath" })
    }

    @Test
    fun should_showTheConnectionLineAndLoadOnReconnect_when_viewedOffline() {
        // Given
        signedIn()
        online.value = false
        answer(linkPath, MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        show()
        awaitTrain()

        // When
        viewLink()

        // Then
        compose.awaitText("Opening a shared routine needs a connection")
        compose.onNodeWithText("Add to my routines").assertIsNotEnabled()
        assertFalse(paths.any { it.contains(shareToken) })

        // When
        online.value = true

        // Then
        compose.awaitText("Loading…")
        compose.await { paths.contains("/api/v1$linkPath") }
        resumePreview.countDown()
    }

    @Test
    fun should_ignoreABadTokenAndShowTheDeadLinkCopy_when_aValidLinkIsUnavailable() {
        // Given
        signedIn()
        show()
        awaitTrain()

        // When
        viewLink("too-short")

        // Then
        compose.waitForIdle()
        compose.onNodeWithText("SHARED ROUTINE").assertDoesNotExist()
        assertFalse(paths.any { it.contains("/token/") })

        // When
        answer(linkPath, MockResponse().setResponseCode(404))
        viewLink()

        // Then
        compose.awaitText("This link is no longer available")
        compose.onNodeWithText("Ask the person who shared it for a new link.").assertExists()
        compose.onNodeWithText("Go to Train").performClick()
        awaitTrain()
    }

    @Test
    fun should_sendOnlyTheValidToken_when_pastingALink() {
        // Given
        signedIn()
        answer(linkPath, MockResponse().setBody(sharedRoutine))
        show()
        awaitTrain()
        compose.onNodeWithContentDescription("Paste a link").performClick()
        compose.awaitText("Add a shared routine")
        val field = compose.onNode(hasSetTextAction() and hasText("Link"))

        // When
        field.performTextInput("https://app.reprise.fyi/share/too-short")
        compose.onNodeWithText("Open").performClick()

        // Then
        compose.awaitText("That is not a Reprise share link. Paste the whole link.")
        assertFalse(paths.any { it.contains("/token/") })

        // When
        field.performTextReplacement(shareToken)
        compose.onNodeWithText("Open").performClick()

        // Then
        compose.awaitText("Upper / lower A")
        assertEquals(1, paths.count { it == "/api/v1$linkPath" })
    }

    @Test
    fun should_showTheDeadLinkCopy_when_theLinkIsSpentDuringAccept() {
        // Given
        signedIn()
        answer(linkPath, MockResponse().setBody(sharedRoutine))
        answer("$linkPath/accept", MockResponse().setResponseCode(404))
        viewLink()
        show()
        compose.awaitText("Upper / lower A")

        // When
        compose.onNodeWithText("Add to my routines").performClick()

        // Then
        compose.awaitText("This link is no longer available")
        assertEquals(1, paths.count { it == "/api/v1$linkPath/accept" })
        assertFalse(paths.contains("/api/v1/sync/pull"))
    }

    private fun inbox() {
        answer(
            "/routine-shares/incoming",
            MockResponse().setBody(
                """{"items":[{"id":"share-1","routineName":"Inbox routine","sharedBy":{"displayName":"Alex"},"exerciseCount":1}]}""",
            ),
        )
        answer("/routine-shares/share-1", MockResponse().setBody(sharedRoutine))
        show()
        compose.awaitText("Inbox routine")
        compose.onNodeWithText("Inbox routine").performScrollTo().performClick()
        compose.awaitText("Upper / lower A")
    }

    @Test
    fun should_removeTheIncomingShare_when_declined() {
        // Given
        signedIn()
        answer("/routine-shares/share-1/decline", MockResponse().setResponseCode(204))
        inbox()

        // When
        compose.onNodeWithText("Decline").performClick()

        // Then
        compose.await { paths.contains("/api/v1/routine-shares/share-1/decline") }
        compose.await { compose.onAllNodes(hasText("Inbox routine")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Upper / lower A").assertDoesNotExist()
        assertFalse(paths.any { it.endsWith("/accept") })
    }

    @Test
    fun should_pullAndOpenTheCopyInTheRoutineEditor_when_anIncomingShareIsAccepted() {
        // Given
        signedIn()
        val copyId = "00000000-0000-7000-8000-000000000801"
        answer("/routine-shares/share-1/accept", MockResponse().setBody("""{"routineId":"$copyId"}"""))
        answer(
            "/sync/pull",
            MockResponse().setBody(
                """{"changes":[{"entityType":"ROUTINE","id":"$copyId","updatedAt":"2026-11-14T16:00:00Z",
                   "name":"My copy","version":1,"exercises":[
                   {"id":"00000000-0000-7000-8000-000000000802","customName":"Bench press","orderIndex":0,"targetSets":4,
                    "targetReps":"6–8","targetRestSeconds":150}]}],"nextCursor":"c1","hasMore":false}""",
            ),
        )
        inbox()

        // When
        compose.onNodeWithText("Add to my routines").performClick()

        // Then
        compose.awaitText("Name")
        compose.onNode(hasSetTextAction() and hasText("My copy")).assertExists()
        compose.awaitText("Bench press")
        assertEquals(0, runBlocking { db.outbox().observeCount().first() })
        assertTrue(paths.indexOf("/api/v1/sync/pull") > paths.indexOf("/api/v1/routine-shares/share-1/accept"))
    }
}
