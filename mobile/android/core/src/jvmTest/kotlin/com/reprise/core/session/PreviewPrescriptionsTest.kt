package com.reprise.core.session

import com.reprise.core.MirrorRow
import com.reprise.core.contractCases
import com.reprise.core.rows
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** The start sheet's reason line reads the prescriptions the preview composed with, not a second guess. */
class PreviewPrescriptionsTest {
    private fun counter(): () -> String {
        var n = 0
        return { "id-${++n}" }
    }

    private fun JsonObject.routine() =
        getValue("routine").jsonObject.let {
            MirrorRow(it.text("id"), it.getValue("data").jsonObject)
        }

    private fun JsonObject.mirrors() =
        getValue("mirrors").jsonObject.let {
            StartMirrors(it.rows(), it.rows("places"), it.rows("exercises"), WeightUnit.of(it.text("unit")))
        }

    @Test
    fun should_composeTheSameSession_when_thePreviewsPrescriptionsAreAppliedByHand() {
        contractCases("session-compose.json", "previewFrom").forEach { case ->
            // Given
            val routine = case.routine()
            val mirrors = case.mirrors()
            val performedOn = case.text("performedOn")
            val placeId = case.textOrNull("placeId")

            // When
            val prescriptions = prescriptionsFor(routine, placeId, performedOn, mirrors)

            // Then: one per entry with an exercise id, and exactly what previewFrom applied
            val ids =
                routine.data
                    .objectList("exercises")
                    .mapNotNull { it.asString("exerciseId") }
                    .toSet()
            assertEquals(ids, prescriptions.keys, case.text("name"))
            assertEquals(
                previewFrom(routine, placeId, performedOn, mirrors, counter()),
                composeFromRoutine(
                    routine,
                    lastValuesByExercise(mirrors.sessions, ids.toList()),
                    performedOn,
                    counter(),
                    effectivePlaceId(placeId, routine.data["placeId"]),
                    null,
                    prescriptions,
                    mirrors.exercises,
                ),
                case.text("name"),
            )
        }
    }
}
