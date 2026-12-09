package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
class RoutineOfflineJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.airplaneMode(false)

    @Test
    fun should_keepPerSetRepsOnTheServer_when_aRoutineIsCreatedOffline() {
        val name = "Offline routine ${UUID.randomUUID().toString().take(8)}"
        val squat = "Journey squat"
        val press = "Journey press"
        rig.launch().use {
            // Given: signed in on Train, then the gym's signal drops
            rig.signIn(compose)
            rig.airplaneMode(true)
            compose.awaitText("Offline")

            // When: two by-name exercises are added through the picker and one has uneven reps
            compose.awaitText("New routine").performScrollTo().performClick()
            compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput(name)
            addByName(squat)
            compose.awaitText("Add set").performScrollTo().performClick()
            setReps(1, "8")
            setReps(2, "6")
            compose.onNodeWithContentDescription("Close $squat").performScrollTo().performClick()
            addByName(press)
            compose.awaitText("Save").performClick()

            // Then: Train has the local routine, with a per-set-aware write still waiting
            compose.awaitText(name).assertExists()
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 1 }
            val local = checkNotNull(rig.localRoutine(name)) { "Offline routine did not reach the mirror" }
            assertEquals(JsonPrimitive(true), rig.pendingRoutine(local.id)?.get("perSetTargets"))

            // When: the signal returns, then the server holds both entries and the exact reps
            rig.airplaneMode(false)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val server = rig.routine(local.id)
            assertEquals(name, server.name)
            assertEquals(listOf(squat, press), server.exercises.map { it["customName"]!!.jsonPrimitive.content })
            val first = server.exercises.first()
            assertEquals(2, first["targetSets"]!!.jsonPrimitive.int)
            assertEquals(listOf("8", "6"), first["targetSetReps"]!!.jsonArray.map { it.jsonPrimitive.content })
        }
    }

    private fun addByName(exercise: String) {
        compose.awaitText("Add exercise").performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasText("Search exercises"), JOURNEY_TIMEOUT)
        compose.onNode(hasSetTextAction() and hasText("Search exercises")).performTextInput(exercise)
        compose.awaitText("Add “$exercise” by name").performClick()
        compose.onNodeWithContentDescription("Close $exercise").assertExists()
    }

    private fun setReps(
        set: Int,
        value: String,
    ) {
        val field = compose.onNodeWithContentDescription("Set $set reps").performScrollTo()
        field.performClick()
        field.performTextReplacement(value)
        field.performImeAction()
    }
}
