package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class BalanceOfflineJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "balance-offline")

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    @Test
    fun should_showTheSyncedSessionsMuscleBars_when_thePhoneIsOffline() {
        rig.withFixtures(compose, "/workout-sessions", "/routines") {
            // Given: a completed session has synced to the server.
            val routine = rig.prepareBenchSession(compose)
            compose.logBenchSession()
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            assertEquals(
                "COMPLETED",
                rig
                    .sessionFrom(routine)
                    ?.get("status")
                    ?.jsonPrimitive
                    ?.content,
            )

            // When: Muscle balance opens for the first time, with airplane mode on.
            rig.airplaneMode(true)
            compose.awaitText("Offline")
            rig.openTab(compose, "Stats")
            compose.awaitText("Stats need a connection.")
            compose.awaitText("Muscle balance").performClick()

            // Then: the phone draws bars from its synced session and catalogue.
            for ((muscle, sets) in listOf("Chest" to "1.0", "Shoulders" to "0.5", "Triceps" to "0.5")) {
                val bar = hasText(muscle) and hasText(sets)
                compose.waitUntilAtLeastOneExists(bar, JOURNEY_TIMEOUT)
                compose.onNode(bar).performScrollTo().assertIsDisplayed()
            }
        }
    }
}
