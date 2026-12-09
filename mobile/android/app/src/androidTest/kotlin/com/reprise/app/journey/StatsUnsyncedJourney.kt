package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class StatsUnsyncedJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "stats-unsynced")

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    @Test
    fun should_replaceTheUnsyncedNoticeWithARecord_when_theSignalReturnsOnStats() {
        rig.withFixtures(compose, "/workout-sessions", "/routines") {
            // Given: a catalogue routine has reached the phone before the gym loses signal.
            rig.prepareBenchSession(compose)
            rig.airplaneMode(true)
            compose.awaitText("Offline")

            // When: a weighted set is logged and the session is completed offline.
            compose.logBenchSession()
            rig.openTab(compose, "Stats")

            // Then: Stats counts the unsynced session and the board has no row for it yet.
            val notice = "1 session on this device isn't synced yet and isn't counted."
            val record = hasClickAction() and hasText(BENCH_PRESS) and hasText("Top weight") and hasText("60 kg")
            compose.awaitText(notice).assertIsDisplayed()
            compose.awaitText("Stats need a connection.")
            compose.onNode(hasText(BENCH_PRESS)).assertDoesNotExist()

            // When: connectivity returns while Stats remains open.
            rig.airplaneMode(false)

            // Then: the board renders the new record and the unsynced notice disappears.
            compose.waitUntilAtLeastOneExists(record, JOURNEY_TIMEOUT)
            compose.onNode(record).assertIsDisplayed()
            compose.waitUntilDoesNotExist(hasText(notice), JOURNEY_TIMEOUT)
        }
    }
}
