package com.reprise.app.auth

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RegisterScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = AuthRig()
    private var signedIn = 0
    private var wentBack = 0

    @After
    fun tearDown() = rig.close()

    private fun show() =
        compose.setContent {
            RegisterScreen(viewModel = rig.viewModel, onSignedIn = { signedIn++ }, onBack = { wentBack++ })
        }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun createButton() =
        compose
            .onNode(
                hasText("Create account") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role),
            ).performScrollTo()

    private fun fill(
        code: String = " rpi_7QK2M9XD ",
        name: String = " Sam ",
        email: String = " sam@example.com ",
        password: String = "correct horse battery",
    ) {
        field("Invite code").performTextInput(code)
        field("Display name").performTextInput(name)
        field("Email").performTextInput(email)
        field("Password").performTextInput(password)
    }

    @Test
    fun should_showTheFrameCopy_when_opened() {
        // Given / When
        show()

        // Then
        compose.onNodeWithText("Reprise is invite-only. Use the code from the person who invited you.").assertExists()
        compose.onNodeWithText("At least 12 characters. No other rules.").assertExists()
        compose.onNodeWithContentDescription("Back to sign in").performClick()
        assertEquals(1, wentBack)
    }

    @Test
    fun should_explainEveryFieldAndFocusTheInviteCode_when_submittedBlank() {
        // Given
        show()

        // When
        createButton().performClick()

        // Then
        compose.onNodeWithText("Enter your invite code.").assertExists()
        compose.onNodeWithText("Enter your display name.").assertExists()
        compose.onNodeWithText("Enter your email.").assertExists()
        compose.onNodeWithText("Use at least 12 characters. This one has 0.").assertExists()
        // The rule replaces the hint rather than sitting beside it.
        compose.onNodeWithText("At least 12 characters. No other rules.").assertDoesNotExist()
        field("Invite code").assertIsFocused()
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_createTheAccountWithTrimmedFields_when_doneIsPressedOnThePassword() {
        // Given
        rig.answerPair("u7")
        show()
        fill()

        // When
        field("Password").performImeAction()

        // Then: the password is sent exactly as typed
        compose.await { signedIn == 1 }
        val body = rig.body()
        assertEquals("rpi_7QK2M9XD", body["inviteCode"].toString().trim('"'))
        assertEquals("Sam", body["displayName"].toString().trim('"'))
        assertEquals("sam@example.com", body["email"].toString().trim('"'))
        assertEquals("correct horse battery", body["password"].toString().trim('"'))
        assertEquals("/api/v1/auth/register", rig.requests.single().path)
        assertEquals("", rig.viewModel.registerPassword)
        assertEquals("", rig.viewModel.inviteCode)
    }

    @Test
    fun should_explainWhatToCheck_when_theInviteIsRefused() {
        // Given
        rig.answerProblem(401, "Invitation is not valid")
        show()
        fill()

        // When
        createButton().performClick()

        // Then: the server's words as sent, then what to do about them
        compose.awaitText("Invitation is not valid")
        compose
            .onNodeWithText(
                "Check the code, and use the email it was sent to. If it still fails, ask for a new invite.",
            ).assertExists()
        assertEquals(0, signedIn)
    }

    @Test
    fun should_notOfferTheInviteHelp_when_anotherRefusalArrives() {
        // Given
        rig.answerProblem(409, "An account already uses this email.")
        show()
        fill()

        // When
        createButton().performClick()

        // Then
        compose.awaitText("An account already uses this email.")
        compose
            .onNodeWithText(
                "Check the code, and use the email it was sent to. If it still fails, ask for a new invite.",
            ).assertDoesNotExist()
    }

    @Test
    fun should_focusTheFieldTheServerNamed_when_itRefusesOne() {
        // Given
        rig.answerProblem(
            400,
            "Validation failed.",
            extra = ""","errors":[{"field":"displayName","message":"Too long."}]""",
        )
        show()
        fill()

        // When
        createButton().performClick()

        // Then
        compose.awaitText("Too long.")
        field("Display name").assertIsFocused()
    }

    @Test
    fun should_moveFieldToFieldAndSaveANewCredential_when_typing() {
        // Given / When
        show()

        // Then
        field("Invite code").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("Display name").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("Email").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("Password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
        field("Email").assert(hasAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS, "newUsername"))
        field("Password").assert(hasAutofillHints("newPassword"))
    }

    @Test
    fun should_fillTheCode_when_pasteIsTapped() {
        // Given
        val clipboard =
            RuntimeEnvironment.getApplication().getSystemService(
                Context.CLIPBOARD_SERVICE,
            ) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("invite", "rpi_PASTED"))
        show()

        // When
        compose.onNodeWithContentDescription("Paste invite code").performClick()

        // Then
        compose.await { rig.viewModel.inviteCode == "rpi_PASTED" }
    }
}
