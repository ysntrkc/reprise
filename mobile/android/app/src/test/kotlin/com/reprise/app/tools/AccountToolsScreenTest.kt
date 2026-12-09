package com.reprise.app.tools

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.stats.StatsCache
import com.reprise.core.api.model.ApiTokenResponse
import com.reprise.core.api.model.CreatedApiTokenResponse
import com.reprise.core.api.model.GrantResponse
import com.reprise.core.api.model.InviteResponse
import com.reprise.core.api.model.InviteSummaryResponse
import com.reprise.core.tools.SYMPTOM_SCOPE_WARNING
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
class AccountToolsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val cache = StatsCache()
    private val online = MutableStateFlow(true)
    private val requests = ConcurrentLinkedQueue<Request>()
    private val replies = ConcurrentLinkedQueue<Pair<Int, String>>()
    private val requestCount get() = requests.size
    private val client =
        ApiClient(
            "https://gym.example/api/v1",
            MemoryTokenStore(StoredTokens("t", "r")),
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    requests.add(request)
                    val (status, body) = checkNotNull(replies.poll())
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(status)
                        .message("Test response")
                        .body(body.toResponseBody())
                        .build()
                }.build(),
        )
    private val tokens = TokenApi(client, online)
    private val grants = GrantApi(client, online)
    private val invites = InviteApi(client, online)
    private val showing = mutableStateOf(true)
    private lateinit var handle: SavedStateHandle
    private lateinit var tokenModel: AccountToolsViewModel<*, CreatedApiTokenResponse>
    private lateinit var inviteModel: AccountToolsViewModel<*, InviteResponse>
    private val secret = "one-time-fixture"
    private val origin = "https://gym.example"

    private fun showTokens() =
        compose.setContent {
            if (showing.value) {
                val model =
                    viewModel {
                        handle = createSavedStateHandle()
                        AccountToolsViewModel<ApiTokenResponse, CreatedApiTokenResponse>(
                            online,
                            cache,
                            TOKENS,
                            tokens::list,
                            tokens::revoke,
                        )
                    }
                tokenModel = model
                TokensScreen(
                    model,
                    tokens::create,
                    onBack = { showing.value = false },
                    onAssistants = {},
                    now = { "2026-11-26T12:00:00Z" },
                )
            }
        }

    private fun showAssistants() =
        compose.setContent {
            val model =
                viewModel {
                    AccountToolsViewModel<GrantResponse, Unit>(online, cache, ASSISTANTS, grants::list, grants::revoke)
                }
            AssistantsScreen(model, "$origin/mcp", onBack = {}, onTokens = {})
        }

    private fun showInvites() =
        compose.setContent {
            if (showing.value) {
                val model =
                    viewModel {
                        handle = createSavedStateHandle()
                        AccountToolsViewModel<InviteSummaryResponse, InviteResponse>(
                            online,
                            cache,
                            INVITES,
                            invites::list,
                            invites::revoke,
                        )
                    }
                inviteModel = model
                InvitesScreen(model, invites::create, origin, { "2026-11-26T12:00:00Z" }, onBack = {
                    showing.value =
                        false
                })
            }
        }

    private fun reply(
        body: String = "",
        status: Int = 200,
    ) {
        replies.add(status to body)
    }

    private fun request(
        method: String,
        path: String,
    ): Request {
        compose.await { requests.isNotEmpty() }
        return checkNotNull(requests.poll()).also {
            assertEquals(method, it.method)
            assertEquals("/api/v1$path", it.url.encodedPath)
        }
    }

    private fun assertJson(
        method: String,
        path: String,
        expected: String,
    ) {
        val body = checkNotNull(request(method, path).body)
        val sent = Buffer().also { body.writeTo(it) }.readUtf8()
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(sent))
    }

    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun copyIsCorrect(
        sensitive: Boolean,
        expected: String,
    ) {
        val clip = compose.activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val primary = checkNotNull(clip.primaryClip)
        assertTrue(primary.getItemAt(0).text.toString() == expected)
        assertEquals(sensitive, primary.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true)
    }

    private fun shareIsCorrect(expected: String) {
        val chooser = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = checkNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertTrue(send.getStringExtra(Intent.EXTRA_TEXT) == expected)
    }

    @Test
    fun should_showAndDropTheToken_when_createdCopiedSharedAndLeft() {
        // Given
        reply("[]")
        reply("""{"id":"t1","token":"$secret"}""", 201)
        reply("""[{"id":"t1","name":"Gym","scopes":["sessions:read"]}]""")
        showTokens()
        compose.awaitText("No tokens yet.")

        // When
        compose.onNodeWithText("Token name").performTextInput(" Gym ")
        compose
            .onNodeWithContentDescription(
                "Sessions Read",
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("Expires after, 90 days").performScrollTo().performClick()
        compose.onNodeWithText("30 days").performClick()
        click("Create token")
        compose.awaitText("You will not see this token again.")
        compose.awaitText("Gym")
        click("Copy")
        copyIsCorrect(sensitive = true, expected = secret)
        click("Share")
        shareIsCorrect(secret)

        // Then
        request("GET", "/api-tokens")
        assertJson("POST", "/api-tokens", """{"name":"Gym","scopes":["sessions:read"],"expiresInDays":30}""")
        request("GET", "/api-tokens")
        assertTrue(tokenModel.created?.token == secret)
        assertTrue(handle.keys().isEmpty())
        compose.onNodeWithContentDescription("Back to Settings").assertHeightIsAtLeast(48.dp).performClick()
        compose.waitForIdle()
        assertTrue(tokenModel.created == null)
    }

    @Test
    @Config(sdk = [33])
    fun should_markTheTokenClipboardSensitive_when_copyingOnAndroid13() {
        // Given
        reply("[]")
        reply("""{"token":"$secret"}""", 201)
        reply("[]")
        showTokens()
        compose.awaitText("No tokens yet.")
        compose.onNodeWithText("Token name").performTextInput("Gym")
        compose.onNodeWithContentDescription("Sessions Read").performScrollTo().performClick()

        // When
        click("Create token")
        compose.awaitText("New API token")
        click("Copy")

        // Then
        copyIsCorrect(sensitive = true, expected = secret)
    }

    @Test
    fun should_warnOnlyForSymptomScopes_when_selectingAccess() {
        // Given
        reply("[]")
        showTokens()
        compose.awaitText("No tokens yet.")

        // When / Then
        fun toggle(label: String) = compose.onNodeWithContentDescription(label).performScrollTo().performClick()
        toggle("Exercises Read")
        compose.onNodeWithText(SYMPTOM_SCOPE_WARNING).assertDoesNotExist()
        toggle("Symptom diary Read")
        compose.onNodeWithText(SYMPTOM_SCOPE_WARNING).assertExists()
        toggle("Symptom diary Log")
        toggle("Symptom diary Read")
        compose.onNodeWithText(SYMPTOM_SCOPE_WARNING).assertExists()
        toggle("Symptom diary Log")
        compose.onNodeWithText(SYMPTOM_SCOPE_WARNING).assertDoesNotExist()
    }

    @Test
    fun should_showTokenDetailsAndRevokeOnlyOnConfirmation_when_listingTokens() {
        // Given
        reply("""[{"id":"t1","name":"Home script","scopes":["sessions:read"],"expiresAt":"2026-12-04T12:00:00Z"}]""")
        reply(status = 204)
        reply("[]")
        showTokens()
        compose.awaitText("Home script")
        compose.onNodeWithText("sessions:read").assertExists()
        compose.onNodeWithText("Last used: Never").assertExists()
        compose.onNodeWithText("Expires 4 Dec 2026").assertExists()

        // When
        compose
            .onNodeWithContentDescription(
                "Revoke Home script",
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("Revoke this token?").assertExists()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(1, requestCount)
        compose.onNodeWithContentDescription("Revoke Home script").performClick()
        compose.onNodeWithContentDescription("Confirm revoke Home script").performClick()

        // Then
        compose.awaitText("No tokens yet.")
        request("GET", "/api-tokens")
        request("DELETE", "/api-tokens/t1")
        request("GET", "/api-tokens")
    }

    @Test
    fun should_showTheGuideAndServerRefusal_when_revokingAnAssistant() {
        // Given
        reply("""[{"id":"g1","clientName":"ChatGPT","clientHost":"chatgpt.com","lastUsedAt":"2026-11-24T12:00:00Z"}]""")
        reply("""{"detail":"The assistant could not be revoked."}""", 422)
        reply(status = 204)
        reply("[]")
        showAssistants()
        compose.awaitText("chatgpt.com")
        compose.onNodeWithText("Last used 24 Nov 2026", substring = true).assertExists()
        compose.onNodeWithText("$origin/mcp").assertExists()
        click("Copy")
        copyIsCorrect(sensitive = false, expected = "$origin/mcp")
        compose
            .onNode(
                hasText("ChatGPT") and hasClickAction(),
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithText("In ChatGPT on the web", substring = true).assertExists()
        click("Claude")
        compose.onNodeWithText("On claude.ai", substring = true).assertExists()
        click("On your computer")
        compose.onNodeWithText("Run the MCP server from a checkout", substring = true).assertExists()

        // When
        compose.onNodeWithContentDescription("Revoke ChatGPT").performScrollTo().performClick()
        compose.onNodeWithText("Revoke this assistant?").assertExists()
        compose
            .onNodeWithText(
                "ChatGPT loses access to your Reprise data at once. To use it again, connect it again.",
            ).assertExists()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(1, requestCount)
        compose.onNodeWithContentDescription("Revoke ChatGPT").performClick()
        compose.onNodeWithContentDescription("Confirm revoke ChatGPT").performClick()
        compose.awaitText("The assistant could not be revoked.")
        compose.onNodeWithContentDescription("Revoke ChatGPT").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Confirm revoke ChatGPT").performClick()

        // Then
        compose.awaitText("No assistants connected yet.")
        request("GET", "/oauth/grants")
        request("DELETE", "/oauth/grants/g1")
        request("DELETE", "/oauth/grants/g1")
        request("GET", "/oauth/grants")
    }

    @Test
    fun should_showInviteStatusesAndShareTheCodeOnce_when_createdAndRevisited() {
        // Given
        val listed =
            """
            [
              {"id":"i1","expiresAt":"2026-12-02T12:00:00Z"},
              {"id":"i2","email":"used@example.org","acceptedAt":"2026-11-19T12:00:00Z"},
              {"id":"i3","email":"old@example.org","expiresAt":"2026-11-12T12:00:00Z"}
            ]
            """.trimIndent()
        reply(listed)
        reply("""{"id":"i1","code":"$secret","expiresAt":"2026-12-02T12:00:00Z"}""", 201)
        reply(listed)
        showInvites()
        compose.awaitText("Pending")
        compose.onNodeWithText("Accepted").assertExists()
        compose.onNodeWithText("Expired").assertExists()
        compose.onNodeWithText("7 days").assertExists()

        // When
        click("Create invite")
        compose.awaitText("Invite code")
        click("Copy code")
        copyIsCorrect(sensitive = true, expected = secret)
        click("Share link")
        shareIsCorrect("$origin/register#code=$secret")

        // Then
        request("GET", "/invites")
        assertJson("POST", "/invites", """{"expiresInDays":7}""")
        request("GET", "/invites")
        assertTrue(inviteModel.created?.code == secret)
        assertTrue(handle.keys().isEmpty())
        click("Invite someone else")
        assertTrue(inviteModel.created == null)
        compose.onNodeWithText("Invite code").assertDoesNotExist()
        reply("""{"id":"i4","code":"$secret","email":"friend@example.org"}""", 201)
        reply(listed)
        compose.onNodeWithText("Email (optional)").performScrollTo().performTextInput("friend@example.org")
        click("1 day")
        click("Create invite")
        compose.awaitText("Invite code")
        assertJson("POST", "/invites", """{"email":"friend@example.org","expiresInDays":1}""")
        compose.onNodeWithContentDescription("Back to Settings").performClick()
        compose.waitForIdle()
        assertTrue(inviteModel.created == null)
    }

    @Test
    fun should_revokeOnlyOnConfirmation_when_anInviteIsSelected() {
        // Given
        reply("""[{"id":"i1","email":"pending@example.org","expiresAt":"2026-12-02T12:00:00Z"}]""")
        reply(status = 204)
        reply("[]")
        showInvites()
        compose.awaitText("Pending")

        // When
        compose.onNodeWithContentDescription("Revoke pending@example.org").performScrollTo().performClick()
        compose.onNodeWithText("Revoke this invite?").assertExists()
        compose.onNodeWithText("The code stops working at once.").assertExists()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(1, requestCount)
        compose.onNodeWithContentDescription("Revoke pending@example.org").performClick()
        compose.onNodeWithContentDescription("Confirm revoke pending@example.org").performClick()

        // Then
        compose.awaitText("No invites yet. Create one above to let someone in.")
        request("GET", "/invites")
        request("DELETE", "/invites/i1")
        request("GET", "/invites")
    }

    @Test
    fun should_disableTokenCreation_when_offline() {
        // Given / When
        online.value = false
        showTokens()

        // Then
        compose.awaitText("The token list needs a connection.")
        compose.onNodeWithText("Create token").assertIsNotEnabled()
        assertEquals(0, requestCount)
    }

    @Test
    fun should_disableAssistantCopy_when_offline() {
        // Given / When
        online.value = false
        showAssistants()

        // Then
        compose.awaitText("The list of assistants needs a connection.")
        compose.onNodeWithText("Copy").assertIsNotEnabled()
        assertEquals(0, requestCount)
    }

    @Test
    fun should_disableInviteCreation_when_offline() {
        // Given / When
        online.value = false
        showInvites()

        // Then
        compose.awaitText("The invite list needs a connection.")
        compose.onNodeWithText("Create invite").assertIsNotEnabled()
        assertEquals(0, requestCount)
    }

    @Test
    fun should_refuseTheInvitesDestination_when_theRoleIsNotAdmin() {
        // Given
        var refused = false

        // When
        compose.setContent {
            AdminInvites(admin = false, onRefused = { refused = true }) {
                error("The Invites screen was composed for a non-admin.")
            }
        }
        compose.waitForIdle()

        // Then
        assertTrue(refused)
        assertEquals(0, requestCount)
    }
}
