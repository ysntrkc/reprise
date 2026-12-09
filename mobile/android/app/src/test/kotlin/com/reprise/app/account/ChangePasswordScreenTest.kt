package com.reprise.app.account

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
import androidx.compose.ui.text.input.ImeAction
import com.reprise.app.auth.AuthRig
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.auth.hasAutofillHints
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.sync.SYNC_META_KEY
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChangePasswordScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = AuthRig()
    private var changed = 0
    private var wentBack = 0

    @Before
    fun signedIn() =
        runBlocking {
            rig.db.meta().put(MetaEntity(key = SYNC_META_KEY, lastUserId = "u1", userEmail = "sam@example.com"))
            rig.tokens.write(StoredTokens("a0", "r0"))
        }

    @After
    fun tearDown() = rig.close()

    private fun show() =
        compose.setContent {
            ChangePasswordScreen(viewModel = rig.viewModel, onChanged = { changed++ }, onBack = { wentBack++ })
        }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun submit() =
        compose
            .onNode(
                hasText("Change password") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role),
            ).performClick()

    private fun fill(
        current: String = "old password",
        new: String = "a brand new password",
    ) {
        field("Current password").performTextInput(current)
        field("New password").performTextInput(new)
    }

    @Test
    fun should_showTheFrameCopy_when_opened() {
        // Given / When
        show()

        // Then
        compose
            .onNodeWithText(
                "You need your current password. The new one needs at least 12 characters.",
            ).assertExists()
        compose.onNodeWithText("At least 12 characters. No other rules.").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, wentBack)
    }

    @Test
    fun should_refuseAShortNewPasswordAndFocusIt_when_submitted() {
        // Given
        show()
        fill(new = "short")

        // When
        submit()

        // Then: nothing is sent
        compose.onNodeWithText("Use at least 12 characters. This one has 5.").assertExists()
        compose.onNodeWithText("At least 12 characters. No other rules.").assertDoesNotExist()
        field("New password").assertIsFocused()
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_returnSignedInWithTheNewPassword_when_theChangeIsAccepted() {
        // Given
        rig.answer(MockResponse().setResponseCode(204))
        rig.answerPair("u1")
        show()
        fill()

        // When: Done on the last field submits
        field("New password").performImeAction()

        // Then
        compose.await { changed == 1 }
        assertEquals("/api/v1/users/me/password", rig.requests[0].path)
        assertEquals("/api/v1/auth/login", rig.requests[1].path)
        assertEquals(StoredTokens("a", "r"), runBlocking { rig.tokens.read() })
        // Nothing typed outlives the form
        assertEquals("", rig.viewModel.currentPassword)
        assertEquals("", rig.viewModel.newPassword)
    }

    @Test
    fun should_markTheCurrentPasswordWrongAndFocusIt_when_theServerRefusesIt() {
        // Given: 403, not 401, so it is never read as an expired session
        rig.answerProblem(403, "Current password is incorrect.")
        show()
        fill()

        // When
        submit()

        // Then: the frame's words under the field, not the server's detail as a notice
        compose.awaitText("Current password is not right")
        field("Current password").assertIsFocused()
        compose.onNodeWithText("Current password is incorrect.").assertDoesNotExist()
        assertEquals(0, changed)
    }

    @Test
    fun should_putTheServersNewPasswordErrorUnderItsField_when_oneArrives() {
        // Given
        rig.answerProblem(
            400,
            "Validation failed.",
            extra = ""","errors":[{"field":"newPassword","message":"Too long."}]""",
        )
        show()
        fill()

        // When
        submit()

        // Then
        compose.awaitText("Too long.")
        field("New password").assertIsFocused()
        compose.onNodeWithText("Validation failed.").assertDoesNotExist()
    }

    @Test
    fun should_countDown_when_rateLimited() {
        // Given
        rig.answerProblem(429, "Too many requests.", retryAfter = "30")
        show()
        fill()

        // When
        submit()

        // Then
        compose.awaitText("Too many attempts. Try again in 0:30.")
    }

    @Test
    fun should_sayItCouldNotConnect_when_offline() {
        // Given
        rig.server.shutdown()
        show()
        fill()

        // When
        submit()

        // Then
        compose.awaitText("Could not connect. Check your connection and try again.")
    }

    @Test
    fun should_offerTheSavedPasswordAndSaveTheNewOne_when_typing() {
        // Given / When
        show()

        // Then
        field("Current password").assert(hasAutofillHints(View.AUTOFILL_HINT_PASSWORD))
        field("New password").assert(hasAutofillHints("newPassword"))
        field("Current password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Next))
        field("New password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))
    }
}
