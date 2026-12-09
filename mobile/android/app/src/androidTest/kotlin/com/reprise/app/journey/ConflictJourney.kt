package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class, ExperimentalUuidApi::class)
class ConflictJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_settleOnTheServersCopy_when_keepTheirsIsChosen() {
        val stamp = Uuid.generateV7().toString().takeLast(6)
        rig.launch().use {
            // Given: signed in and synced
            val place = rig.places().first()
            rig.signIn(compose)
            rig.openSettings(compose)
            compose.waitUntilAtLeastOneExists(hasText("No changes waiting"), JOURNEY_TIMEOUT)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.mirrored("PLACE", place.id) != null }

            // Given: another device renames the place, while this phone renamed it from what it last saw
            rig.renamePlace(place, "Elsewhere $stamp")
            val seen = place["version"].toString().toInt()
            rig.queue("PLACE", place.id, seen, buildJsonObject { put("name", "Phone $stamp") })

            // When
            compose.onNodeWithText("Sync now").performClick()

            // Then: the sheet asks, and keeping theirs settles it
            compose.waitUntilAtLeastOneExists(hasText("This place changed in two places."), JOURNEY_TIMEOUT)
            compose.onNodeWithText("1 OF 1 TO SETTLE").assertExists()
            // Back neither dismisses it nor leaves the app: the choice has to be made. A hidden sheet
            // stays composed, so only "displayed" tells the two apart.
            val choice = hasText("Keep theirs")
            compose.waitUntil(JOURNEY_TIMEOUT) { runCatching { compose.onNode(choice).assertIsDisplayed() }.isSuccess }
            rig.pressBack()
            // `input` returns before the key lands; a dismissal would be over well inside this.
            Thread.sleep(2_000)
            compose.onNode(choice).assertIsDisplayed()
            compose.onNodeWithText("Keep theirs").performClick()
            compose.waitUntilDoesNotExist(hasText("Keep theirs"), JOURNEY_TIMEOUT)
            compose.waitUntilAtLeastOneExists(hasText("No changes waiting"), JOURNEY_TIMEOUT)

            // Then: the phone holds the server's name, and the server never took the phone's
            assertEquals("Elsewhere $stamp", rig.mirrored("PLACE", place.id)!!.name)
            assertEquals("Elsewhere $stamp", rig.places().single { it.id == place.id }.name)
        }
    }
}
