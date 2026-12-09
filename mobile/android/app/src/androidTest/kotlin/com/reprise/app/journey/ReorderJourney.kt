package com.reprise.app.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.reprise.app.ui.DROP_LINE
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class ReorderJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_keepTheNewOrderAfterAPull_when_theThirdExerciseIsHeldAndDragged() {
        val name = "Reorder ${UUID.randomUUID().toString().take(8)}"
        val initial = listOf("Journey deadlift", "Journey row", "Journey curl")
        val expected = listOf(initial[2], initial[0], initial[1])
        rig.launch().use {
            // Given: three routine entries have pulled down and the routine is open for editing
            val id =
                rig.createRoutine(
                    name,
                    initial.mapIndexed {
                        index,
                        exercise,
                        ->
                        strength(exercise, index, 1, 8, 20.0)
                    },
                )
            rig.signIn(compose)
            compose.awaitText(name).performScrollTo().performClick()
            compose.awaitText("Edit").performClick()
            val version =
                checkNotNull(
                    rig.mirrored("ROUTINE", id),
                ) { "Seeded routine did not reach the mirror" }.version

            // When: the third collapsed row is held until the drop line appears, then dragged above the first
            moveThirdToTop(initial.first(), initial.last())
            compose.awaitText("Save").performClick()

            // Then: the next pull carries the updated version and the new order matches the server
            compose.waitUntil(JOURNEY_TIMEOUT) {
                rig.waiting() == 0 &&
                    rig
                        .mirrored("ROUTINE", id)
                        ?.version
                        ?.toInt()
                        ?.let { it > version.toInt() } == true
            }
            val server = rig.routine(id)
            val pulled = checkNotNull(rig.mirrored("ROUTINE", id)) { "Edited routine did not return in the pull" }
            assertEquals(expected, exerciseNames(server))
            assertEquals(listOf(0, 1, 2), server.exercises.map { it["orderIndex"]!!.jsonPrimitive.int })
            assertEquals(server.version, pulled.version)
            assertEquals(expected, exerciseNames(pulled))
        }
    }

    private fun moveThirdToTop(
        firstName: String,
        thirdName: String,
    ) {
        val thirdLabel = "Open $thirdName"
        compose.waitUntilAtLeastOneExists(hasContentDescription(thirdLabel), JOURNEY_TIMEOUT)
        val third = compose.onNodeWithContentDescription(thirdLabel).performScrollTo()
        val first = compose.onNodeWithContentDescription("Open $firstName")
        val firstY = first.fetchSemanticsNode().positionInRoot.y
        val thirdNode = third.fetchSemanticsNode()
        val delta = firstY - (thirdNode.positionInRoot.y + thirdNode.size.height / 2f)
        third.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithTag(DROP_LINE).assertExists()
        third.performTouchInput {
            moveBy(Offset(0f, delta))
            up()
        }
        assertTrue(
            "$thirdName should appear above $firstName after the drop",
            third.fetchSemanticsNode().positionInRoot.y < first.fetchSemanticsNode().positionInRoot.y,
        )
    }

    private fun exerciseNames(routine: JsonObject): List<String> =
        routine.exercises.map { it["customName"]!!.jsonPrimitive.content }
}
