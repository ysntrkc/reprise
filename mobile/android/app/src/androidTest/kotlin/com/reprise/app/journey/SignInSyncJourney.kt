package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SignInSyncJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_showWhatTheServerHolds_when_signedInOnAFreshPhone() {
        rig.launch().use {
            // Given: the account already holds places on the server
            val onServer = rig.places()

            // When: signed in from the keyboard, not the button
            rig.signIn(compose, withEnter = true)

            // Then: the first sync brings them down, and nothing is left to send
            compose.waitUntil(JOURNEY_TIMEOUT) { onServer.all { rig.mirrored("PLACE", it.id) != null } }
            rig.openSettings(compose)
            compose.waitUntilAtLeastOneExists(hasText("No changes waiting"), JOURNEY_TIMEOUT)
            compose.waitUntilAtLeastOneExists(hasText("Last synced", substring = true), JOURNEY_TIMEOUT)

            // Then: and the places screen shows them
            compose.onNodeWithText("Places and equipment").performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText(onServer.first().name), JOURNEY_TIMEOUT)
        }
    }
}
