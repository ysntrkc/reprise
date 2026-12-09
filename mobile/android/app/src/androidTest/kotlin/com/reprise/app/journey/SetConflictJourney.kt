package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class, ExperimentalUuidApi::class)
class SetConflictJourney {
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

    /** [session] with its first set's weight replaced: what the other device saved. */
    private fun withFirstWeight(
        session: JsonObject,
        weightKg: Double,
    ): JsonObject {
        val exercise = session["exercises"]!!.jsonArray.single().jsonObject
        val sets =
            exercise["sets"]!!.jsonArray.map { it.jsonObject }.map {
                if (it["setIndex"]!!.jsonPrimitive.content ==
                    "0"
                ) {
                    JsonObject(it + ("weightKg" to JsonPrimitive(weightKg)))
                } else {
                    it
                }
            }
        val edited = JsonObject(exercise + ("sets" to JsonArray(sets)))
        return JsonObject(session + ("exercises" to JsonArray(listOf(edited))))
    }

    @Test
    fun should_showTheSetBothChangedAndSettleOnTheirs_when_aLoggedSetIsEditedElsewhere() {
        val name = "Bench ${Uuid.generateV7().toString().takeLast(6)}"
        rig.launch().use {
            // Given: a session started on the phone, its first set logged and sent
            rig.discardOpenSessions()
            val routine = rig.createRoutine(name, listOf(strength("Bench press", 0, 2, 5, 60.0)))
            rig.signIn(compose)
            compose.waitUntilAtLeastOneExists(hasText(name), JOURNEY_TIMEOUT)
            compose.onNodeWithText(name).performScrollTo().performClick()
            tap("Start $name")
            tap("Log set 1")
            tap("Skip")
            compose.waitUntil(JOURNEY_TIMEOUT) {
                rig.waiting() == 0 &&
                    rig
                        .sessionFrom(routine)
                        ?.sets
                        ?.first()
                        ?.first()
                        ?.get("completed")
                        ?.jsonPrimitive
                        ?.boolean == true
            }

            // Given: another device corrects that set's weight, while the phone, offline, logs the next
            rig.replaceSession(withFirstWeight(rig.sessionFrom(routine)!!, 70.0))
            rig.airplaneMode(true)
            tap("Log set 2")
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() > 0 }

            // When: the signal returns
            rig.airplaneMode(false)

            // Then: the sheet names the set and each copy's value of it
            compose.waitUntilAtLeastOneExists(hasText("This session changed in two places."), JOURNEY_TIMEOUT)
            compose.waitUntilAtLeastOneExists(hasText("Bench press, set 1"), JOURNEY_TIMEOUT)
            compose.waitUntilAtLeastOneExists(hasText("60 kg × 5"), JOURNEY_TIMEOUT)
            compose.waitUntilAtLeastOneExists(hasText("70 kg × 5"), JOURNEY_TIMEOUT)

            // When
            compose.onNodeWithText("Keep theirs").performClick()

            // Then: settled on the other device's copy, on the phone and on the server
            compose.waitUntilDoesNotExist(hasText("Keep theirs"), JOURNEY_TIMEOUT)
            compose.waitUntil(JOURNEY_TIMEOUT) { rig.waiting() == 0 }
            val server = rig.sessionFrom(routine)!!
            val mirrored = rig.mirrored("WORKOUT_SESSION", server.id)!!
            for (copy in listOf(server, mirrored)) {
                val (first, second) = copy.sets.single()
                assertEquals(70.0, first["weightKg"]!!.jsonPrimitive.double, 0.0)
                assertFalse(second["completed"]!!.jsonPrimitive.boolean)
            }
        }
    }
}
