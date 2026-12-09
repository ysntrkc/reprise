package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class, ExperimentalUuidApi::class)
class LogOfflineJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    private fun tap(label: String) {
        compose.waitUntilAtLeastOneExists(hasText(label), JOURNEY_TIMEOUT)
        compose.onNodeWithText(label).performClick()
    }

    @Test
    fun should_landTheWholeSessionOnTheServer_when_itWasLoggedWithoutSignal() {
        val name = "Push ${Uuid.generateV7().toString().takeLast(6)}"
        rig.launch().use {
            // Given: a routine on the server reaches the phone, then the gym's signal drops
            rig.discardOpenSessions()
            val routine =
                rig.createRoutine(
                    name,
                    listOf(strength("Bench press", 0, 2, 5, 60.0), strength("Barbell row", 1, 2, 8, 40.0)),
                )
            rig.signIn(compose)
            compose.waitUntilAtLeastOneExists(hasText(name), JOURNEY_TIMEOUT)
            rig.airplaneMode(true)
            compose.waitUntilAtLeastOneExists(hasText("Offline", substring = true), JOURNEY_TIMEOUT)

            // When: started from Today, every set logged (the last with one rep fewer), and completed
            compose.onNodeWithText(name).performScrollTo().performClick()
            tap("Start $name")
            tap("Log set 1")
            tap("Skip")
            tap("Log set 2")
            tap("Skip")
            compose.waitUntilAtLeastOneExists(hasText("Barbell row"), JOURNEY_TIMEOUT)
            tap("Log set 1")
            tap("Skip")
            compose.onNode(hasSetTextAction() and hasText("Reps")).performTextReplacement("7")
            tap("Log set 2")
            compose.waitUntilAtLeastOneExists(hasText("Complete session"), JOURNEY_TIMEOUT)
            // The footer's button is the last drawn; the list carries its own.
            compose.onAllNodesWithText("Complete session").onLast().performClick()
            // Then: it waits on the phone
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() > 0 }

            // When: the signal returns
            rig.airplaneMode(false)

            // Then: the server holds the session as logged, every set with its values
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val session = rig.sessionFrom(routine)!!
            assertEquals("COMPLETED", session["status"]!!.jsonPrimitive.content)
            val logged =
                session.sets.map { sets ->
                    sets.map {
                        Triple(
                            it["completed"]!!.jsonPrimitive.boolean,
                            it["weightKg"]!!.jsonPrimitive.double,
                            it["reps"]!!.jsonPrimitive.int,
                        )
                    }
                }
            assertEquals(
                listOf(
                    listOf(Triple(true, 60.0, 5), Triple(true, 60.0, 5)),
                    listOf(Triple(true, 40.0, 8), Triple(true, 40.0, 7)),
                ),
                logged,
            )
        }
    }
}
