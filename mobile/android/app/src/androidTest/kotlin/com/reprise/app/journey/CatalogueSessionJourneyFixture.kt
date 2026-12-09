package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal const val BENCH_PRESS = "Barbell Bench Press - Medium Grip"
private const val ROUTINE = "Journey bench press"

internal fun JourneyRig.prepareBenchSession(compose: ComposeTestRule): String {
    val exerciseId = catalogueExerciseId(BENCH_PRESS)
    val fields = strength(BENCH_PRESS, 0, 1, 8, 60.0, 60) - "customName"
    val exercise = JsonObject(fields + ("exerciseId" to JsonPrimitive(exerciseId)))
    val routineId = createRoutine(ROUTINE, listOf(exercise))
    signIn(compose)
    compose.awaitText(ROUTINE)
    compose.waitUntil(JOURNEY_TIMEOUT) { mirrored("EXERCISE", exerciseId) != null }
    return routineId
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.logBenchSession() {
    awaitText(ROUTINE).performScrollTo().performClick()
    awaitText("Start $ROUTINE").performClick()
    awaitText("Log set 1").performClick()
    awaitText("Skip").performClick()
    waitUntilAtLeastOneExists(hasText("Complete session"), JOURNEY_TIMEOUT)
    onAllNodesWithText("Complete session").onLast().performClick()
    awaitText("Save as routine")
    onNodeWithContentDescription("Back to Train").performClick()
    awaitText("Empty session")
}
