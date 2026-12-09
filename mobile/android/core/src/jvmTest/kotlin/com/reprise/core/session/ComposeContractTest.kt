package com.reprise.core.session

import com.reprise.core.MirrorRow
import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.place.Place
import com.reprise.core.place.defaultPlaceId
import com.reprise.core.progression.Prescription
import com.reprise.core.rows
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.texts
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class ComposeContractTest {
    /** Ids minted in order, so a case pins which id lands where. */
    private fun counter(): () -> String {
        var n = 0
        return { "id-${++n}" }
    }

    private fun JsonObject.row(key: String) =
        getValue(key).jsonObject.let {
            MirrorRow(it.text("id"), it.getValue("data").jsonObject)
        }

    private inline fun <reified T> JsonObject.byExercise(
        key: String,
        field: String,
    ): Map<String, T>? =
        (this[key] as? JsonArray)?.associate {
            it.jsonObject.text("exerciseId") to
                it.jsonObject.getValue(field).decoded<T>()
        }

    private fun JsonObject.mirrors() =
        getValue("mirrors").jsonObject.let {
            StartMirrors(it.rows(), it.rows("places"), it.rows("exercises"), WeightUnit.of(it.text("unit")))
        }

    private fun JsonObject.places() =
        getValue("places")
            .jsonArray
            .map {
                it.jsonObject
            }.map { Place(it.text("id"), it.text("name"), it.getValue("archived").jsonPrimitive.boolean) }

    private fun JsonObject.drafts() =
        getValue("sessions").jsonArray.map { it.jsonObject }.map {
            Session(
                performedOn = it.text("performedOn"),
                placeId = it.textOrNull("placeId"),
                status = SessionStatus.DRAFT,
                startedAt = it.textOrNull("startedAt"),
            )
        }

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "eligibleSetsFor" to { c -> encoded(eligibleSetsFor(c.rows(), c.text("exerciseId"))) },
            "lastValuesByExercise" to { c ->
                JsonArray(
                    lastValuesByExercise(c.rows(), c.texts("exerciseIds")).map { (exerciseId, sets) ->
                        buildJsonObject {
                            put("exerciseId", exerciseId)
                            put("sets", encoded(sets))
                        }
                    },
                )
            },
            "composeFromRoutine" to { c ->
                val session =
                    composeFromRoutine(
                        routine = c.row("routine"),
                        lastValues = c.byExercise<List<EligibleSet>>("lastValues", "sets")!!,
                        performedOn = c.text("performedOn"),
                        mintId = counter(),
                        placeId = c.textOrNull("placeId"),
                        note = c.textOrNull("note"),
                        prescriptions = c.byExercise<Prescription>("prescriptions", "prescription"),
                        exercises = c["exercises"]?.rows().orEmpty(),
                    )
                encodeSession(session)
            },
            "frozenTargetWeightKg" to { c ->
                val prescription = (c["prescription"] as? JsonObject)?.decoded<Prescription>()
                JsonPrimitive(
                    frozenTargetWeightKg(
                        prescription,
                        c.getValue("entry").jsonObject,
                        c.getValue("hasHistory").jsonPrimitive.boolean,
                    ),
                )
            },
            "splitTargetReps" to { c -> encoded(splitTargetReps(c.textOrNull("target"))) },
            "startDay" to { c ->
                JsonPrimitive(startDay(c.text("stamp"), c.getValue("offsetMinutes").jsonPrimitive.int))
            },
            "previewFrom" to { c ->
                encodeSession(
                    previewFrom(
                        c.row("routine"),
                        c.textOrNull("placeId"),
                        c.text("performedOn"),
                        c.mirrors(),
                        counter(),
                    ),
                )
            },
            "effectivePlaceId" to
                { c -> JsonPrimitive(effectivePlaceId(c.textOrNull("optionPlaceId"), c["routinePlaceId"])) },
            "defaultPlaceId" to { c -> JsonPrimitive(defaultPlaceId(c.places(), c.drafts())) },
        )

    @Test
    fun should_composeAsTheWebDoes_when_theSharedCasesRun() {
        runCases("session-compose.json", run)
    }

    @Test
    fun should_readLastValuesAsTheWebDoes_when_theSharedCasesRun() {
        runCases("last-values.json", run)
    }

    @Test
    fun should_matchTheSharedPerSetContract_when_composingFromARoutine() {
        contractDocument(
            "session-from-routine-per-set.json",
        ).getValue("cases").jsonArray.map { it.jsonObject }.forEach { case ->
            // Given: the history as last values, warm-ups out
            val entry = case.getValue("entry").jsonObject
            val history =
                (case["history"] as? JsonArray)
                    .orEmpty()
                    .map { it.jsonObject }
                    .filter {
                        it.textOrNull("setType") !=
                            "WARMUP"
                    }.map {
                        EligibleSet(it.asInt("reps"), null, it.asNumber("weightKg"), false, null)
                    }
            val routine = MirrorRow("routine", buildJsonObject { put("exercises", JsonArray(listOf(entry))) })

            // When
            val exercise =
                composeFromRoutine(
                    routine,
                    mapOf(entry.text("exerciseId") to history),
                    "2026-08-27",
                    counter(),
                ).exercises.single()

            // Then
            val expected = case.getValue("expected").jsonObject
            val name = case.text("name")
            val encodedExercise = sessionJson.encodeToJsonElement(SessionExercise.serializer(), exercise).jsonObject
            listOf("targetReps", "targetWeightKg").forEach {
                assertJsonEquals(expected.getValue(it), encodedExercise.getValue(it), "$name: $it")
            }
            assertJsonEquals(
                expected["targetSetReps"] ?: JsonNull,
                encodedExercise.getValue("targetSetReps"),
                "$name: targetSetReps",
            )
            assertJsonEquals(
                expected["note"] ?: JsonNull,
                encodedExercise.getValue("note"),
                "$name: note",
            )
            mapOf("reps" to "reps", "repsLabel" to "repsLabel", "weightKg" to "weightKg").forEach { (key, field) ->
                val actual = JsonArray(encodedExercise.getValue("sets").jsonArray.map { it.jsonObject.getValue(field) })
                assertJsonEquals(expected.getValue(key), actual, "$name: $key")
            }
            assertEquals(expected.getValue("reps").jsonArray.size, exercise.sets.size, name)
        }
    }
}
