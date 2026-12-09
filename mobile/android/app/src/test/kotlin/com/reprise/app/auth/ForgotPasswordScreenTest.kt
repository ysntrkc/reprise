package com.reprise.app.auth

import android.content.Intent
import android.view.View
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ForgotPasswordScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = AuthRig()
    private var sent = 0
    private var wentBack = 0

    @After
    fun tearDown() = rig.close()

    private fun showForm(carried: String = "") {
        rig.viewModel.signInEmail = carried
        rig.viewModel.openForgotPassword()
        compose.setContent {
            ForgotPasswordScreen(viewModel = rig.viewModel, onSent = { sent++ }, onBack = { wentBack++ })
        }
    }

    private fun showSent(email: String = "sam@example.com") {
        rig.answer(MockResponse().setResponseCode(204))
        rig.viewModel.forgotEmail = email
        rig.viewModel.requestReset {}
        compose.await { rig.viewModel.resetSentTo != null }
        rig.requests.clear()
        compose.setContent { ResetLinkSentScreen(viewModel = rig.viewModel, onBack = { wentBack++ }) }
    }

    private fun emailField() = compose.onNode(hasSetTextAction() and hasText("Email"))

    private fun sendButton() =
        compose.onNode(hasText("Send reset link") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))

    @Test
    fun should_prefillAndSaySo_when_theEmailCameFromSignIn() {
        // Given / When
        showForm(carried = " sam@example.com ")

        // Then
        emailField().assert(hasText("sam@example.com"))
        compose.onNodeWithText("Carried over from sign in.").assertExists()
        compose.onNodeWithText("Enter your email and we’ll send a link to choose a new password.").assertExists()
        compose
            .onNodeWithText(
                "The link opens in your browser. Choose the new password there, then sign in here with it.",
            ).assertExists()
        emailField().assert(hasAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS))
    }

    @Test
    fun should_notClaimACarriedEmail_when_signInWasEmpty() {
        // Given / When
        showForm()

        // Then
        compose.onNodeWithText("Carried over from sign in.").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to sign in").performClick()
        assertEquals(1, wentBack)
    }

    @Test
    fun should_refuseAMalformedAddressWithoutSending_when_submitted() {
        // Given
        showForm()
        emailField().performTextInput("sam@example")

        // When
        sendButton().performClick()

        // Then
        compose.onNodeWithText("Enter a valid email address.").assertExists()
        emailField().assertIsFocused()
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_moveOn_when_theServerAcceptsTheRequest() {
        // Given
        rig.answer(MockResponse().setResponseCode(204))
        showForm(carried = "sam@example.com")

        // When
        emailField().performImeAction()

        // Then
        compose.await { sent == 1 }
        assertEquals("sam@example.com", rig.viewModel.resetSentTo)
        assertEquals("/api/v1/auth/password/forgot", rig.requests.single().path)
    }

    @Test
    fun should_stayOnTheForm_when_theRequestNeverArrives() {
        // Given
        rig.server.shutdown()
        showForm(carried = "sam@example.com")

        // When
        sendButton().performClick()

        // Then: frame 05 is only for a request the server accepted
        compose.awaitText("Could not connect. Check your connection and try again.")
        assertEquals(0, sent)
        assertNull(rig.viewModel.resetSentTo)
    }

    @Test
    fun should_showTheSentCopy_when_theLinkWasSent() {
        // Given / When
        showSent()

        // Then
        compose.onNodeWithText("Check your email").assertExists()
        compose
            .onNodeWithText(
                "If an account uses this email, we’ll send a reset link. Check your inbox, and the spam folder. The link works once.",
            ).assertExists()
        compose.onNodeWithText("Back to sign in").performClick()
        assertEquals(1, wentBack)
    }

    @Test
    fun should_postTheSameAddressAgain_when_sendAgainIsTapped() {
        // Given
        showSent(email = "sam@example.com")
        rig.answer(MockResponse().setResponseCode(204))

        // When
        compose.onNodeWithText("Send again").performClick()

        // Then
        compose.await { rig.requests.size == 1 }
        assertEquals("sam@example.com", rig.body()["email"].toString().trim('"'))
    }

    @Test
    fun should_openTheMailApp_when_openEmailAppIsTapped() {
        // Given
        showSent()

        // When
        compose.onNodeWithText("Open email app").performClick()

        // Then: the user's own mail app, chosen by Android, not a mailto: compose screen
        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals(Intent.ACTION_MAIN, started.action)
        assertTrue(started.selector!!.hasCategory(Intent.CATEGORY_APP_EMAIL))
    }
}
