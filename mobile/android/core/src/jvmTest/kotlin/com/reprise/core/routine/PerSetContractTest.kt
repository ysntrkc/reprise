package com.reprise.core.routine

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

internal val perSetCaseKeys =
    setOf(
        "resizeSets",
        "repsForSet",
        "startingWeightForSet",
        "entryFigure",
        "rowsOf",
        "commitCell",
        "entryFromRows",
        "missingRepsSet",
        "draftSignature",
    )

private fun revive(value: JsonElement): JsonElement =
    when (value) {
        is JsonObject -> {
            if ("\$number" in value) {
                JsonPrimitive(
                    value
                        .getValue("\$number")
                        .jsonPrimitive.content
                        .toDouble(),
                )
            } else {
                JsonObject(value.mapValues { revive(it.value) })
            }
        }

        is JsonArray -> {
            JsonArray(value.map(::revive))
        }

        else -> {
            value
        }
    }

private fun perSetEntry(value: JsonObject): RoutineEntry =
    parseRoutineEntry(
        JsonObject(mapOf("id" to JsonPrimitive("entry"), "orderIndex" to JsonPrimitive(0)) + value),
    )

private fun entryResult(
    entry: RoutineEntry,
    source: JsonObject,
): JsonObject =
    JsonObject(
        routineEntryDocument(entry).filterKeys {
            it !in setOf("id", "orderIndex") || it in source
        },
    )

private fun setRows(value: JsonObject): SetRows =
    SetRows(
        value.getValue("reps").jsonArray.map {
            it.jsonPrimitive.content
        },
        value.getValue("weights").jsonArray.map { it.jsonPrimitive.doubleOrNull },
    )

class PerSetContractTest {
    @Test
    fun should_dropTheMappedAbsentWeightColumn_when_sanitizingPerSetReps() {
        // Given
        val entry =
            RoutineEntry(
                id = "entry",
                orderIndex = 0,
                targetSetReps = listOf("12", "10"),
                nullFields = setOf("targetSetWeightsKg"),
            )
        // When
        val result = routineEntryDocument(sanitizeExercise(entry))
        // Then
        assertEquals(false, result.containsKey("targetSetWeightsKg"))
    }

    @Test
    fun should_applyPerSetAndDraftRules_when_theRecordedWebCasesRun() {
        // Given
        val cases = contractDocument("routine-editor.json").filterKeys { it in perSetCaseKeys }
        assertEquals(perSetCaseKeys, cases.keys)
        cases.forEach { (key, rows) ->
            rows.jsonArray.forEach { row ->
                val c = revive(row).jsonObject
                val args = c.getValue("args").jsonArray
                val source = args[0] as? JsonObject
                val entry = { perSetEntry(checkNotNull(source)) }
                val index = { args[1].jsonPrimitive.int }
                // When
                val actual: JsonElement =
                    when (key) {
                        "resizeSets" -> {
                            entryResult(resizeSets(entry(), index()), checkNotNull(source))
                        }

                        "repsForSet" -> {
                            repsForSet(entry(), index())?.let(::JsonPrimitive) ?: JsonNull
                        }

                        "startingWeightForSet" -> {
                            startingWeightForSet(entry(), index())?.let(::JsonPrimitive) ?: JsonNull
                        }

                        "entryFigure" -> {
                            JsonPrimitive(entryFigure(entry()))
                        }

                        "rowsOf" -> {
                            rowsOf(entry()).let {
                                buildJsonObject {
                                    put("reps", JsonArray(it.reps.map(::JsonPrimitive)))
                                    put(
                                        "weights",
                                        JsonArray(
                                            it.weights.map { w ->
                                                w?.let(::JsonPrimitive)
                                                    ?: JsonNull
                                            },
                                        ),
                                    )
                                }
                            }
                        }

                        "commitCell" -> {
                            if (c["column"]?.jsonPrimitive?.content == "reps") {
                                JsonArray(
                                    commitCell(
                                        args[0].jsonArray.map {
                                            it.jsonPrimitive.content
                                        },
                                        index(),
                                        args[2].jsonPrimitive.content,
                                    ) { it.trim().isEmpty() }.map(::JsonPrimitive),
                                )
                            } else {
                                JsonArray(
                                    commitCell(
                                        args[0].jsonArray.map { it.jsonPrimitive.doubleOrNull },
                                        index(),
                                        args[2].jsonPrimitive.doubleOrNull,
                                    ) {
                                        it == null
                                    }.map { it?.let(::JsonPrimitive) ?: JsonNull },
                                )
                            }
                        }

                        "entryFromRows" -> {
                            entryResult(
                                entryFromRows(entry(), setRows(args[1].jsonObject), args[2].jsonPrimitive.boolean),
                                checkNotNull(source),
                            )
                        }

                        "missingRepsSet" -> {
                            missingRepsSet(entry())?.let(::JsonPrimitive) ?: JsonNull
                        }

                        "draftSignature" -> {
                            JsonPrimitive(
                                draftSignature(parseDraft(args[0].jsonObject)) ==
                                    draftSignature(parseDraft(args[1].jsonObject)),
                            )
                        }

                        else -> {
                            error(key)
                        }
                    }
                // Then
                assertJsonEquals(c.getValue("expected"), actual, "$key: ${c["name"]}")
            }
        }
    }
}
