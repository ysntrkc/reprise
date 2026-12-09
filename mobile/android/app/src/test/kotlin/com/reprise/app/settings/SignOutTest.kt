package com.reprise.app.settings

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Port of `web/src/routes/SignOutControl.test.tsx`'s three states, on the Settings screen. */
@RunWith(RobolectricTestRunner::class)
class SignOutTest {
    @get:Rule val compose = createComposeRule()
    private val rig = SettingsRig()
    private var signedOut = 0

    @After
    fun tearDown() = rig.close()

    private val warning2 =
        "Signing out deletes everything on this device, including 2 unsent changes. This cannot be undone."

    private fun show() {
        compose.setContent {
            SettingsScreen(
                viewModel = rig.viewModel,
                versionName = "0.1.0",
                onChangePassword = {},
                onSignedOut = { signedOut++ },
            )
        }
        compose.await { rig.viewModel.state.value != null }
    }

    private fun tapSignOut() {
        compose.await { rig.viewModel.state.value != null }
        compose.onNodeWithText("Sign out").performScrollTo().performClick()
    }

    @Test
    fun should_signOutAtOnce_when_nothingIsWaiting() {
        // Given: a confirmation on a lossless action only teaches the user to dismiss confirmations
        show()

        // When
        tapSignOut()

        // Then
        compose.await { signedOut == 1 }
        assertEquals(1, rig.signOuts)
        compose.onNodeWithText("Sign out?").assertDoesNotExist()
    }

    @Test
    fun should_warnWithTheCountAndOfferASyncFirst_when_changesAreWaitingOnline() {
        // Given: dead letters are unsent work too
        rig.queued(1)
        rig.deadLetter()
        show()

        // When
        tapSignOut()

        // Then
        compose.onNodeWithText("Sign out?").assertExists()
        compose.onNodeWithText(warning2).assertExists()
        // The dialog's own, beside the account card's
        assertEquals(2, compose.onAllNodes(hasText("Sync now")).fetchSemanticsNodes().size)
        assertEquals(0, rig.signOuts)

        // When
        compose.onNodeWithText("Sign out anyway").performClick()

        // Then
        compose.await { signedOut == 1 }
        assertEquals(1, rig.signOuts)
    }

    @Test
    fun should_useTheSingular_when_oneChangeIsWaiting() {
        // Given
        rig.queued(1)
        show()

        // When
        tapSignOut()

        // Then
        compose
            .onNodeWithText(
                "Signing out deletes everything on this device, including 1 unsent change. This cannot be undone.",
            ).assertExists()
    }

    @Test
    fun should_notOfferASync_when_offline() {
        // Given: a sync that cannot run would be a false promise
        rig.queued(2)
        rig.online.value = false
        show()

        // When
        tapSignOut()

        // Then: the account card's own button is the only "Sync now" left
        compose.onNodeWithText(warning2).assertExists()
        assertEquals(1, compose.onAllNodes(hasText("Sync now")).fetchSemanticsNodes().size)
    }

    @Test
    fun should_closeWithoutSigningOut_when_theQueueDrainsWhileOpen() {
        // Given
        rig.queued(2)
        show()
        tapSignOut()
        compose.onNodeWithText(warning2).assertExists()

        // When: a background sync empties the queue
        rig.clearOutbox()

        // Then: a count reaching zero is not a tap
        compose.await { compose.onAllNodes(hasText("Sign out?")).fetchSemanticsNodes().isEmpty() }
        assertEquals(0, rig.signOuts)
    }

    @Test
    fun should_runTheSyncAndSayItIsAlreadyRunning_when_anotherRunHoldsIt() {
        // Given
        rig.queued(2)
        rig.runAnswer = { null }
        show()
        tapSignOut()

        // When
        compose.onAllNodes(hasText("Sync now"))[1].performClick()

        // Then
        compose.awaitText("A sync is already running. Try again in a moment.")
        assertEquals(1, rig.runs)
        assertEquals(0, rig.signOuts)
    }

    @Test
    fun should_sayTheSyncFailedWithItsReason_when_itThrows() {
        // Given
        rig.queued(2)
        rig.runAnswer = { throw IllegalStateException("Server said no.") }
        show()
        tapSignOut()

        // When
        compose.onAllNodes(hasText("Sync now"))[1].performClick()

        // Then
        compose.awaitText("The sync did not complete.")
        compose.onNodeWithText("Server said no.").assertExists()
    }

    @Test
    fun should_keepCancelAvailable_when_aSyncIsInFlight() {
        // Given: a slow network must never leave no lossless way out
        rig.queued(2)
        rig.syncGate = CompletableDeferred()
        show()
        tapSignOut()
        compose.onAllNodes(hasText("Sync now"))[1].performClick()
        compose.await { rig.runs == 1 }

        // When
        compose.onNodeWithText("Cancel").performClick()

        // Then
        compose.await { compose.onAllNodes(hasText("Sign out?")).fetchSemanticsNodes().isEmpty() }
        assertEquals(0, rig.signOuts)
    }

    @Test
    fun should_sayNothingWasDeleted_when_signingOutFails() {
        // Given
        rig.signOutFails = IllegalStateException("disk full")
        show()

        // When
        tapSignOut()

        // Then
        compose.awaitText("Sign out could not complete. Nothing was deleted — try again.")
        assertEquals(0, signedOut)
    }
}
