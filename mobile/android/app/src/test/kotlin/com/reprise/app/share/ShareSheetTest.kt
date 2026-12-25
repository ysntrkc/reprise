package com.reprise.app.share

import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class ShareSheetTest {
    @get:Rule val compose = createComposeRule()
    private val rig = ShareRig()
    private val viewModel get() = rig.viewModel
    private val link get() = rig.link

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_showTheNeutralConfirmationAndThePendingLine_when_sendingByEmail() {
        // Given
        runBlocking {
            rig.outbox.enqueue(OutboxMutation("ROUTINE", "routine", SyncOperation.UPSERT, 2, STAMP, queuedAt = STAMP))
        }
        rig.reply(code = 204)
        show()

        // When
        compose.awaitText("The last synced version is shared")
        compose.onNode(hasSetTextAction() and hasText("Email address")).performTextInput("alex@example.test")
        compose.onNodeWithText("Send").performClick()

        // Then
        compose.awaitText("Sent, if that address has a Reprise account")
        assertEquals("""{"email":"alex@example.test"}""", rig.request().bodyText())
        runBlocking { rig.db.outbox().delete("ROUTINE", "routine") }
        compose.await {
            !viewModelPending()
        }
    }

    @Test
    fun should_renderTheCreatedLinkAndOpenTheShareChooser_when_creatingAShare() {
        // Given / When
        createLink()

        // Then
        compose.onNodeWithText("Link created").assertExists()
        compose.onNodeWithText("Anyone with the link · expires in 30 days").assertExists()
        compose.onNodeWithText(link).assertExists()
        assertEquals("""{"link":{"reusable":true,"expiresInDays":30}}""", rig.request().bodyText())
        compose.onNodeWithText("Share", substring = false).performClick()
        val chooser = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(link, send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun should_copyTheLinkAndLetTheSystemConfirm_when_onApi36() {
        // Given
        createLink()
        // When
        compose.onNodeWithText("Copy").performClick()
        // Then
        assertEquals(link, clipboard().primaryClip?.getItemAt(0)?.text)
        compose.onNodeWithText("Copied").assertDoesNotExist()
    }

    @Test
    fun should_copyTheLinkAndShowLocalFeedback_when_onApi32() {
        // Given
        createLink()
        // When
        val sdk = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 32)
        try {
            compose.onNodeWithText("Copy").performClick()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
        // Then
        assertEquals(link, clipboard().primaryClip?.getItemAt(0)?.text)
        compose.awaitText("Copied")
    }

    @Test
    fun should_hidePendingSendsAndRefreshAfterRevoking_when_viewingSharedSoFar() {
        // Given
        rig.reply(
            """{"items":[
          {"id":"link-id","kind":"LINK","status":"PENDING","reusable":true,"acceptedCount":2,"expiresAt":"2026-11-25T12:00:00Z","createdAt":"$STAMP"},
          {"id":"accepted","kind":"EMAIL","status":"ACCEPTED","recipient":{"displayName":"Alex"},"createdAt":"$STAMP"},
          {"id":"declined","kind":"EMAIL","status":"DECLINED","createdAt":"$STAMP"},
          {"id":"pending","kind":"EMAIL","status":"PENDING","recipient":{"displayName":"Hidden"}}
        ]}""",
        )
        rig.reply(code = 204)
        rig.reply(
            """{"items":[{"id":"link-id","kind":"LINK","status":"REVOKED","reusable":true,"createdAt":"$STAMP"}]}""",
        )
        show()

        // When
        compose.onNodeWithText("Shared so far").performClick()

        // Then
        compose.awaitText("Alex")
        compose.onNodeWithText("LINKS").assertExists()
        compose.onNodeWithText("ANSWERED SENDS").assertExists()
        compose.onNodeWithText("Declined").assertExists()
        compose.onNodeWithText("Hidden").assertDoesNotExist()
        compose.onNodeWithText("2 acceptances", substring = true).assertExists()
        compose.onNodeWithText("Revoke").performClick()
        compose.await { compose.onAllNodes(hasText("Revoked", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Revoke").assertDoesNotExist()
        // The row reads Revoked before the refresh is sent, so wait for that request too.
        compose.await { rig.requests.size == 3 }
        assertEquals("GET", rig.request().method)
        val revoke = rig.request()
        assertEquals("DELETE", revoke.method)
        assertEquals("/api/v1/routine-shares/link-id", revoke.url.encodedPath)
        assertEquals("GET", rig.request().method)
        compose.onNodeWithContentDescription("Back to Share Pull A").performClick()
        compose.onNodeWithText("Share Pull A").assertExists()
    }

    @Test
    fun should_refuseAllSharing_when_theConnectionDrops() {
        // Given
        show()
        // When
        rig.online.value = false
        // Then
        compose.awaitText("Sharing needs a connection")
        compose.onNodeWithText("Send to a person").assertDoesNotExist()
        compose.onNodeWithText("Shared so far").assertDoesNotExist()
        compose.onNodeWithText("Close").assertIsEnabled()
        assertEquals(0, rig.requests.size)
    }

    private fun createLink() {
        rig.reply("""{"url":"/share/${rig.token}"}""")
        show()
        compose.onNodeWithText("Create a link").performClick()
        compose.onNodeWithText("Anyone with the link").performClick()
        compose.onNodeWithText("30 days").performClick()
        compose.onNodeWithText("Create link").performScrollTo().performClick()
        compose.awaitText("Link created")
    }

    private fun show() {
        viewModel.open()
        compose.setContent { ShareSheet(viewModel, "Pull A") }
        compose.awaitText("Send to a person")
    }

    private fun viewModelPending() =
        compose.onAllNodes(hasText("The last synced version is shared")).fetchSemanticsNodes().isNotEmpty()

    private fun clipboard() = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)

    private companion object {
        const val STAMP = "2026-11-19T10:00:00Z"
    }
}
