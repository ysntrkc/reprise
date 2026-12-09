package com.reprise.core.routine

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import com.reprise.core.session.isLinkedAt
import com.reprise.core.session.linkAt
import com.reprise.core.session.unlinkAt
import com.reprise.core.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RoutineEditorContractTest {
    @Test
    fun should_applyTheWebRules_when_theSharedEditorCasesRun() {
        // Given
        val document = contractDocument("routine-editor.json")
        assertEquals(
            setOf(
                "sanitize",
                "withOrderIndex",
                "reorder",
                "remove",
                "linkAt",
                "unlinkAt",
                "isLinkedAt",
                "copyName",
                "duplicate",
                "parse",
            ),
            document.keys - perSetCaseKeys,
        )
        document.filterKeys { it !in perSetCaseKeys }.forEach { (key, rows) ->
            rows.jsonArray.forEach { row ->
                val c = row.jsonObject
                val args = c.getValue("args").jsonArray
                val ids = (c["ids"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty().iterator()
                val mint = { ids.next() }
                val entries = { args[0].jsonArray.map { parseRoutineEntry(it.jsonObject) } }
                val gap = { args[1].jsonPrimitive.int }
                // When
                val run: () -> JsonElement = {
                    when (key) {
                        "sanitize" -> {
                            if (c.text("kind") == "routine") {
                                routineDocument(sanitizeRoutine(parseDraft(args[0].jsonObject)))
                            } else {
                                routineEntryDocument(sanitizeExercise(parseRoutineEntry(args[0].jsonObject)))
                            }
                        }

                        "withOrderIndex" -> {
                            routineDocument(withOrderIndex(parseDraft(args[0].jsonObject)))
                        }

                        "reorder" -> {
                            JsonArray(
                                reorderExercises(
                                    entries(),
                                    gap(),
                                    args[2].jsonPrimitive.int,
                                ).map(::routineEntryDocument),
                            )
                        }

                        "remove" -> {
                            JsonArray(removeExerciseAt(entries(), gap()).map(::routineEntryDocument))
                        }

                        "linkAt" -> {
                            JsonArray(linkAt(entries(), gap(), mint).map(::routineEntryDocument))
                        }

                        "unlinkAt" -> {
                            JsonArray(unlinkAt(entries(), gap(), mint).map(::routineEntryDocument))
                        }

                        "isLinkedAt" -> {
                            JsonPrimitive(isLinkedAt(entries(), gap()))
                        }

                        "copyName" -> {
                            JsonPrimitive(copyName(args[0].jsonPrimitive.content))
                        }

                        "duplicate" -> {
                            routineDocument(duplicateRoutine(parseDraft(args[0].jsonObject), mint))
                        }

                        "parse" -> {
                            routineDocument(parseRoutine(args[0].jsonObject))
                        }

                        else -> {
                            error(key)
                        }
                    }
                }
                // Then
                if (c["error"] != null) {
                    assertEquals(c.text("error"), assertFailsWith<IllegalArgumentException> { run() }.message)
                } else {
                    assertJsonEquals(c.getValue("expected"), run(), "$key: ${c.text("name")}")
                }
            }
        }
    }

    @Test
    fun should_pickOnlyAuthoredFields_when_aPulledDocumentBecomesAPayload() {
        // Given: the web's pulled-row duplicate fixture carries server-owned state.
        val row =
            contractDocument("routine-editor.json")
                .getValue("duplicate")
                .jsonArray
                .last()
                .jsonObject
        val source = row.getValue("args").jsonArray[0].jsonObject
        // When
        val payload = toPayload(parseRoutine(source))
        // Then
        assertEquals(setOf("name", "description", "placeId", "archived", "exercises", "perSetTargets"), payload.keys)
        assertEquals(JsonPrimitive(true), payload["perSetTargets"])
        val entry = payload.getValue("exercises").jsonArray[0].jsonObject
        assertEquals(null, entry["bodyweight"])
        val explicitFalse = JsonObject(entry + ("bodyweight" to JsonPrimitive(false)))
        val falseSource = JsonObject(source + ("exercises" to JsonArray(listOf(explicitFalse))))
        val falsePayload = toPayload(parseRoutine(falseSource))
        assertEquals(JsonPrimitive(false), falsePayload.getValue("exercises").jsonArray[0].jsonObject["bodyweight"])
    }
}
