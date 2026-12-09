package com.reprise.app.auth

import android.view.View
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.input.ImeAction
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SignInScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = AuthRig()
    private var signedIn = 0
    private var openedForgot = 0
    private var openedRegister = 0

    @After
    fun tearDown() = rig.close()

    private fun show() =
        compose.setContent {
            SignInScreen(
                viewModel = rig.viewModel,
                onSignedIn = { signedIn++ },
                onForgotPassword = { openedForgot++ },
                onCreateAccount = { openedRegister++ },
            )
        }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun signInButton() =
        compose.onNode(hasText("Sign in") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))

    private fun fill(
        email: String = "sam@example.com",
        password: String = "correct horse battery",
    ) {
        field("Email").performTextInput(email)
        field("Password").performTextInput(password)
    }

    @Test
    fun should_showTheFrameCopy_when_opened() {
        // Given / When
        show()

        // Then
        compose.onNodeWithText("Your training, on this phone, even without signal.").assertExists()
        compose.onNodeWithText("New here? You need an invite from someone already on Reprise.").assertExists()
        compose.onNodeWithText("Forgot password?").assertExists()
        compose.onNodeWithText("Create account").performClick()
        assertEquals(1, openedRegister)
    }

    @Test
    fun should_explainEachEmptyFieldAndFocusTheFirst_when_submittedBlank() {
        // Given
        show()

        // When
        signInButton().performClick()

        // Then: nothing is sent
        compose.onNodeWithText("Enter your email.").assertExists()
        compose.onNodeWithText("Enter your password.").assertExists()
        field("Email").assertIsFocused()
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_signInFromTheKeyboard_when_doneIsPressedOnThePassword() {
        // Given
        rig.answerPair()
        show()
        fill(email = "  sam@example.com ")

        // When
        field("Password").performImeAction()

        // Then: the email is trimmed, the password is sent as typed
        compose.await { signedIn == 1 }
        assertEquals("sam@example.com", rig.body()["email"].toString().trim('"'))
        assertEquals("correct horse battery", rig.body()["password"].toString().trim('"'))
        assertEquals(1, rig.syncsStarted)
        // Signing out later must not find the password still typed
        assertEquals("", rig.viewModel.signInPassword)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun should_signIn_when_enterIsPressedOnThePassword() {
        // Given: a phone with a keyboard attached, or the emulator's host keyboard
        rig.answerPair()
        show()
        fill()

        // When
        field("Password").performKeyInput { pressKey(Key.Enter) }

        // Then: the same as tapping Sign in
        compose.await { signedIn == 1 }
        assertEquals("/api/v1/auth/login", rig.requests.single().path)
    }

    @Test
    fun should_moveToThePassword_when_nextIsPressedOnTheEmail() {
        // Given
        show()
        field("Email").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("Password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

        // When
        field("Email").performTextInput("sam@example.com")
        field("Email").performImeAction()

        // Then
        field("Password").assertIsFocused()
    }

    @Test
    fun should_offerSavedCredentials_when_theFieldsAreAutofilled() {
        // Given / When
        show()

        // Then
        field("Email").assert(hasAutofillHints(View.AUTOFILL_HINT_USERNAME, View.AUTOFILL_HINT_EMAIL_ADDRESS))
        field("Password").assert(hasAutofillHints(View.AUTOFILL_HINT_PASSWORD))
    }

    @Test
    fun should_showTheServersDetailAsIs_when_theCredentialsAreRefused() {
        // Given
        rig.answerProblem(401, "Email or password is incorrect.")
        show()
        fill()

        // When
        signInButton().performClick()

        // Then
        compose.awaitText("Email or password is incorrect.")
        assertEquals(0, signedIn)
    }

    @Test
    fun should_putTheErrorUnderItsFieldAndFocusIt_when_theServerNamesAField() {
        // Given
        rig.answerProblem(
            400,
            "Validation failed.",
            extra = ""","errors":[{"field":"email","message":"Must be a well-formed email address."}]""",
        )
        show()
        fill()

        // When
        signInButton().performClick()

        // Then: under the field, not as a second copy in the notice
        compose.awaitText("Must be a well-formed email address.")
        field("Email").assertIsFocused()
        compose.onNodeWithText("Validation failed.").assertDoesNotExist()
    }

    @Test
    fun should_showTheDetail_when_theServerNamesOnlyAFieldThisFormLacks() {
        // Given
        rig.answerProblem(400, "Validation failed.", extra = ""","errors":[{"field":"inviteCode","message":"Nope."}]""")
        show()
        fill()

        // When
        signInButton().performClick()

        // Then: a refusal is never invisible
        compose.awaitText("Validation failed.")
        compose.onNodeWithText("Nope.").assertDoesNotExist()
    }

    @Test
    fun should_countDownAndHoldTheButton_when_rateLimited() {
        // Given
        rig.answerProblem(429, "Too many requests.", retryAfter = "47")
        show()
        fill()

        // When
        signInButton().performClick()

        // Then: one polite announcement that does not repeat the ticking digits
        compose.awaitText("Too many attempts. Try again in 0:47.")
        compose
            .onNode(hasContentDescription("Too many attempts. Please wait before trying again."))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        signInButton().assertIsNotEnabled()
        // Not only the button: the keyboard's Done reaches the same submit.
        field("Password").performImeAction()
        compose.waitForIdle()
        assertEquals(1, rig.requests.size)

        // When: a second passes on the wall clock
        rig.nowMillis += 1_000
        compose.mainClock.advanceTimeBy(1_000)

        // Then
        compose.onNodeWithText("Too many attempts. Try again in 0:46.").assertExists()

        // When: the phone wakes after the deadline
        rig.nowMillis += 60_000
        compose.mainClock.advanceTimeBy(1_000)

        // Then
        compose
            .onNode(
                hasContentDescription("Too many attempts. Please wait before trying again."),
            ).assertDoesNotExist()
        signInButton().assertIsEnabled()
    }

    @Test
    fun should_sayItCouldNotConnect_when_theServerIsUnreachable() {
        // Given
        rig.server.shutdown()
        show()
        fill()

        // When
        signInButton().performClick()

        // Then
        compose.awaitText("Could not connect. Check your connection and try again.")
    }

    @Test
    fun should_sayItCouldNotConnect_when_aProxyAnswersInsteadOfTheApi() {
        // Given: a 502 page from the edge, with no trace id, never reached the API
        rig.answer(MockResponse().setResponseCode(502).setBody("<html>Bad gateway</html>"))
        show()
        fill()

        // When
        signInButton().performClick()

        // Then
        compose.awaitText("Could not connect. Check your connection and try again.")
    }

    @Test
    fun should_sendOnce_when_tappedAgainWhileInFlight() {
        // Given
        rig.hold()
        rig.answerPair()
        show()
        fill()

        // When
        signInButton().performClick()
        compose.await { rig.requests.size == 1 }
        signInButton().assertIsNotEnabled()
        rig.viewModel.signIn { signedIn++ }
        rig.release()

        // Then
        compose.await { signedIn == 1 }
        assertEquals(1, rig.requests.size)
    }

    @Test
    fun should_carryTheEmailInMemory_when_forgotPasswordIsOpened() {
        // Given
        show()
        field("Email").performTextInput(" sam@example.com ")

        // When
        compose.onNodeWithText("Forgot password?").performClick()

        // Then
        assertEquals(1, openedForgot)
        assertEquals("sam@example.com", rig.viewModel.forgotEmail)
        assertTrue(rig.viewModel.forgotEmailCarried)
    }
}
