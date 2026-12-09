package com.reprise.core.routine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Structural equality ignores untouched controls while retaining explicit false and null fields. */
fun draftSignature(draft: RoutineDraft): JsonObject {
    val fields =
        routineDocument(draft) +
            mapOf(
                "description" to JsonPrimitive(draft.description ?: ""),
                "placeId" to JsonPrimitive(draft.placeId ?: ""),
                "archived" to JsonPrimitive(draft.archived ?: false),
                "exercises" to
                    JsonArray(
                        draft.exercises.map { entry ->
                            JsonObject(
                                routineEntryDocument(entry) +
                                    mapOf(
                                        "exerciseId" to (entry.exerciseId?.let(::JsonPrimitive) ?: JsonNull),
                                        "supersetGroup" to (entry.supersetGroup?.let(::JsonPrimitive) ?: JsonNull),
                                    ),
                            )
                        },
                    ),
            )
    return checkNotNull(signatureValue(JsonObject(fields), "")).let { it as JsonObject }
}

private fun signatureValue(
    value: JsonElement,
    key: String,
): JsonElement? =
    when (value) {
        is JsonObject -> {
            JsonObject(
                value
                    .mapNotNull { (name, field) ->
                        signatureValue(field, name)?.let { name to it }
                    }.toMap(),
            )
        }

        is JsonArray -> {
            JsonArray(value.mapIndexed { index, field -> signatureValue(field, index.toString()) ?: JsonNull })
        }

        is JsonPrimitive -> {
            when {
                value.isString && value.content == "" && key != "name" -> null
                !value.isString && value.doubleOrNull?.isFinite() == false -> null
                else -> value
            }
        }
    }
