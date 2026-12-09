package com.reprise.app.auth

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuthNavHostTest {
    @get:Rule val compose = createComposeRule()
    private val rig = AuthRig()
    private var signedIn = 0

    @After
    fun tearDown() = rig.close()

    private fun show() = compose.setContent { AuthNavHost(viewModel = rig.viewModel, onSignedIn = { signedIn++ }) }

    @Test
    fun should_carryTheEmailThroughTheResetAndBack_when_thePasswordIsForgotten() {
        // Given
        rig.answer(MockResponse().setResponseCode(204))
        show()
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput("sam@example.com")

        // When
        compose.onNodeWithText("Forgot password?").performClick()
        compose.onNodeWithText("Carried over from sign in.").assertExists()
        compose.onNodeWithText("Send reset link").performClick()
        compose.awaitText("Check your email")
        compose.onNodeWithText("Back to sign in").performClick()

        // Then: back on sign in, with the address still typed
        compose.awaitText("Your training, on this phone, even without signal.")
        compose.onNode(hasSetTextAction() and hasText("Email")).assert(hasText("sam@example.com"))
    }

    @Test
    fun should_returnToSignIn_when_backIsTappedOnCreateAccount() {
        // Given
        show()

        // When
        compose.onNodeWithText("Create account").performClick()
        compose.onNodeWithText("Reprise is invite-only. Use the code from the person who invited you.").assertExists()
        compose.onNodeWithContentDescription("Back to sign in").performClick()

        // Then
        compose.awaitText("Your training, on this phone, even without signal.")
        assertEquals(0, signedIn)
    }
}
