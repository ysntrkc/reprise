package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class, ExperimentalUuidApi::class)
class OfflineReconnectJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    @Test
    fun should_keepTheWriteAndSendItOnce_when_thePhoneComesBackOnline() {
        val name = "Garage ${Uuid.generateV7().toString().takeLast(6)}"
        rig.launch().use {
            // Given: signed in, synced, then the gym's signal drops
            val before = rig.places()
            rig.signIn(compose)
            compose.waitUntil(JOURNEY_TIMEOUT) { before.all { rig.mirrored("PLACE", it.id) != null } }
            rig.openSettings(compose)
            compose.waitUntilAtLeastOneExists(hasText("Last synced", substring = true), JOURNEY_TIMEOUT)
            rig.airplaneMode(true)
            compose.waitUntilAtLeastOneExists(hasText("offline now", substring = true), JOURNEY_TIMEOUT)

            // When: a place is written offline
            val id = Uuid.generateV7().toString()
            rig.queue("PLACE", id, null, buildJsonObject { put("name", name) })

            // Then: it waits, and signing out says what it would destroy
            compose.waitUntilAtLeastOneExists(hasText("1 change waiting"), JOURNEY_TIMEOUT)
            compose.onNodeWithText("Sign out").performScrollTo().performClick()
            compose
                .onNodeWithText(
                    "Signing out deletes everything on this device, including 1 unsent change. This cannot be undone.",
                ).assertExists()
            compose.onNodeWithText("Cancel").performClick()

            // When: the signal returns
            rig.airplaneMode(false)

            // Then: the write goes up, and comes back down as the server's row
            compose.waitUntilAtLeastOneExists(hasText("No changes waiting"), JOURNEY_TIMEOUT)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.mirrored("PLACE", id)?.name == name }

            // Then: exactly once
            assertEquals(1, rig.places().count { it.name == name })
        }
    }
}
