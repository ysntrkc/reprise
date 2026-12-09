package com.reprise.core.routine

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractCases
import com.reprise.core.session.Session
import com.reprise.core.session.parseMirroredSession
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Hand-built web fixtures omit fields unrelated to composition; supply the model's required fields. */
internal fun sessionCase(data: JsonObject): Session {
    val entries =
        (data["exercises"] as? JsonArray).orEmpty().mapIndexed { index, element ->
            val entry = element.jsonObject
            val sets =
                (entry["sets"] as? JsonArray).orEmpty().mapIndexed { setIndex, set ->
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive("set-$setIndex"),
                            "setIndex" to JsonPrimitive(setIndex),
                            "perSide" to JsonPrimitive(false),
                            "completed" to JsonPrimitive(false),
                        ) + set.jsonObject,
                    )
                }
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("entry-$index"),
                    "kind" to JsonPrimitive("STRENGTH"),
                    "bodyweight" to JsonPrimitive(false),
                ) + entry + ("sets" to JsonArray(sets)),
            )
        }
    return assertNotNull(
        parseMirroredSession(
            JsonObject(
                mapOf(
                    "status" to JsonPrimitive("COMPLETED"),
                    "performedOn" to JsonPrimitive("2026-10-09"),
                ) + data + ("exercises" to JsonArray(entries)),
            ),
        ),
    )
}

private fun withoutNulls(value: JsonElement): JsonElement =
    when (value) {
        is JsonObject -> JsonObject(value.filterValues { it != JsonNull }.mapValues { withoutNulls(it.value) })
        is JsonArray -> JsonArray(value.map(::withoutNulls))
        else -> value
    }

class FromSessionContractTest {
    @Test
    fun should_keepRawComposition_when_theServerCasesRun() {
        // Given
        contractCases("routine-from-session.json", "cases").forEach { c ->
            val session = sessionCase(c.getValue("session").jsonObject)
            // When
            val draft = composeFromSession(session, c.textOrNull("explicitName"))
            val document = routineDocument(draft)
            val actual =
                JsonObject(
                    document + (
                        "exercises" to
                            JsonArray(
                                draft.exercises.map {
                                    JsonObject(routineEntryDocument(it) - "id")
                                },
                            )
                    ),
                )
            // Then: this fixture deliberately keeps the session order and superset keys.
            assertJsonEquals(withoutNulls(c.getValue("expected")), withoutNulls(actual), c.text("name"))
            assertEquals(null, draft.description)
            draft.exercises.forEach {
                assertEquals(null, it.targetWeightKg)
                assertEquals(null, it.targetSetWeightsKg)
                assertEquals(null, it.targetDurationSeconds)
            }
        }
    }

    @Test
    fun should_sortMintAndClearSingletons_when_theClientNormalizesBeforeSaving() {
        // Given: the web normalization examples, combined with the editor's save boundary.
        val session =
            sessionCase(
                Json
                    .parseToJsonElement(
                        """{"exercises":[
            {"orderIndex":2,"customName":"Second","supersetGroup":"pair"},
            {"orderIndex":0,"customName":"Zeroth","supersetGroup":"singleton"},
            {"orderIndex":1,"customName":"First","supersetGroup":"pair"}]}""",
                    ).jsonObject,
            )
        var next = 0
        // When
        val draft = withOrderIndex(routineFromSession(session, "Renumbered Routine") { "new-${++next}" })
        // Then
        assertEquals(listOf("Zeroth", "First", "Second"), draft.exercises.map { it.customName })
        assertEquals(listOf(0, 1, 2), draft.exercises.map { it.orderIndex })
        assertEquals(listOf("new-1", "new-2", "new-3"), draft.exercises.map { it.id })
        assertEquals(listOf(null, "pair", "pair"), draft.exercises.map { it.supersetGroup })
    }

    @Test
    fun should_matchJavaWhitespace_when_theWebClassifiesCodeUnits() {
        // Given
        val whitespace =
            listOf(
                0x20,
                0x1680,
                0x2000,
                0x2006,
                0x2008,
                0x200a,
                0x2028,
                0x2029,
                0x205f,
                0x3000,
            ) + (0x09..0x0d) + (0x1c..0x1f)
        val other = listOf(0x00a0, 0x2007, 0x202f, 0xfeff, 'A'.code)
        // When / Then
        whitespace.forEach { assertEquals(true, isJavaWhitespace(it), it.toString(16)) }
        other.forEach { assertEquals(false, isJavaWhitespace(it), it.toString(16)) }
        assertEquals("\u00a0", stripJava("\u001f\u00a0\u3000"))
    }
}
