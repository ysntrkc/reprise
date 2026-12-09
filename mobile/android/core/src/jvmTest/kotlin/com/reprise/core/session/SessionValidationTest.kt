package com.reprise.core.session

import com.reprise.core.contractDocument
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SessionValidationTest {
    private val document = contractDocument("session-validation.json")

    @Test
    fun should_acceptOrRefuseAtTheSameField_when_theSharedCasesRun() {
        val base = document.getValue("base").jsonObject
        document.getValue("validate").jsonArray.map { it.jsonObject }.forEach { case ->
            // Given
            val name = case.getValue("name").jsonPrimitive.content
            val draft =
                sessionJson.decodeFromJsonElement(
                    Session.serializer(),
                    applyChanges(base, case.getValue("changes").jsonArray),
                )
            val expected = case.getValue("expected").jsonObject

            // When
            val result = validateSession(draft)

            // Then
            if (expected.getValue("valid").jsonPrimitive.boolean) {
                assertEquals(Validation.Valid, result, name)
            } else {
                assertIs<Validation.Invalid>(result, name)
                assertEquals(expected.getValue("path").jsonPrimitive.content, result.path, name)
            }
        }
    }

    @Test
    fun should_explainTheRefusalInPlainWords_when_aWeightHasTooManyDecimals() {
        // Given
        val base = sessionJson.decodeFromJsonElement(Session.serializer(), document.getValue("base"))
        val set = base.exercises[0].sets[0].copy(weightKg = 20.251)
        val draft = base.copy(exercises = listOf(base.exercises[0].copy(sets = listOf(set))))

        // When
        val result = validateSession(draft) as Validation.Invalid

        // Then: the web's wording
        assertEquals("weight takes at most two decimal places", result.message)
    }

    /** Each change replaces the value at a dotted path ("exercises.0.sets.0.rpe"), as the web test does. */
    private fun applyChanges(
        base: JsonObject,
        changes: JsonArray,
    ): JsonElement =
        changes.fold(base as JsonElement) { doc, change ->
            val path =
                change.jsonObject
                    .getValue("path")
                    .jsonPrimitive.content
                    .split('.')
            replace(doc, path, change.jsonObject.getValue("value"))
        }

    private fun replace(
        node: JsonElement,
        path: List<String>,
        value: JsonElement,
    ): JsonElement {
        if (path.isEmpty()) return value
        val key = path.first()
        return when (node) {
            is JsonObject -> {
                JsonObject(node + (key to replace(node[key] ?: JsonNull, path.drop(1), value)))
            }

            is JsonArray -> {
                JsonArray(
                    node.mapIndexed { i, e ->
                        if (i ==
                            key.toInt()
                        ) {
                            replace(e, path.drop(1), value)
                        } else {
                            e
                        }
                    },
                )
            }

            else -> {
                error("no $key in $node")
            }
        }
    }
}
