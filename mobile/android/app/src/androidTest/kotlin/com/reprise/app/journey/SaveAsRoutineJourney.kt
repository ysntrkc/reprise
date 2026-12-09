package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class SaveAsRoutineJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    @Test
    fun should_startFromTheCopy_when_aCompletedSessionIsSavedAsARoutineOffline() {
        val suffix = UUID.randomUUID().toString().take(8)
        val sourceName = "Session source $suffix"
        val copyName = "Session copy $suffix"
        val exercise = "Journey bench press"
        rig.launch().use {
            // Given: a completed session with one logged working set
            rig.discardOpenSessions()
            val sourceId = rig.createRoutine(sourceName, listOf(strength(exercise, 0, 1, 8, 60.0, 60)))
            rig.signIn(compose)
            compose.awaitText(sourceName).performScrollTo().performClick()
            compose.awaitText("Start $sourceName").performClick()
            compose.awaitText("Log set 1").performClick()
            compose.awaitText("Skip").performClick()
            compose.waitUntilAtLeastOneExists(hasText("Complete session"), JOURNEY_TIMEOUT)
            compose.onAllNodesWithText("Complete session").onLast().performClick()
            compose.awaitText("Save as routine").assertExists()
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            assertEquals(
                "COMPLETED",
                rig
                    .sessionFrom(sourceId)
                    ?.get("status")
                    ?.jsonPrimitive
                    ?.content,
            )

            // When: the completed session is saved as a routine while airplane mode is on
            rig.airplaneMode(true)
            compose.waitUntil(JOURNEY_TIMEOUT) { !rig.online() }
            compose.awaitText("Save as routine").performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText("Save routine"), JOURNEY_TIMEOUT)
            compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement(copyName)
            compose.awaitText("Save routine").performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText("Saved from your session", substring = true), JOURNEY_TIMEOUT)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 1 }
            val local = checkNotNull(rig.localRoutine(copyName)) { "Session copy did not reach the mirror" }

            // Then: it reaches the server and can start another session from Train
            rig.airplaneMode(false)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val server = rig.routine(local.id)
            assertEquals(copyName, server.name)
            assertEquals(
                exercise,
                server.exercises
                    .single()["customName"]!!
                    .jsonPrimitive.content,
            )
            compose.onNodeWithContentDescription("Back to Train").performClick()
            compose.awaitText("Save as routine").assertExists()
            compose.onNodeWithContentDescription("Back to Train").performClick()
            compose.awaitText(copyName).performScrollTo().performClick()
            compose.awaitText("Start $copyName").performClick()
            compose.awaitText(exercise).assertIsDisplayed()
            compose.awaitText("Log set 1").assertIsDisplayed()
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val started = rig.sessionFrom(local.id)
            assertEquals("DRAFT", started?.get("status")?.jsonPrimitive?.content)
            rig.discardOpenSessions()
        }
    }
}
