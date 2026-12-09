package com.reprise.core.routine

import com.reprise.core.session.LoggingKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

/** Read a pulled row as the web's draftFromRowData does, with empty form defaults. */
fun parseRoutine(data: JsonObject): RoutineDraft =
    parseDraft(data).let {
        it.copy(
            description = it.description ?: "",
            placeId = it.placeId ?: "",
            archived =
                it.archived == true,
        )
    }

/** Reads an existing editor draft without replacing its absent optional controls. */
internal fun parseDraft(data: JsonObject): RoutineDraft =
    RoutineDraft(
        name = data.text("name") ?: "",
        description = data.text("description"),
        placeId = data.text("placeId"),
        archived = (data["archived"] as? JsonPrimitive)?.booleanOrNull,
        exercises = (data["exercises"] as? JsonArray).orEmpty().map { parseRoutineEntry(it.jsonObject) },
    )

fun parseRoutineEntry(data: JsonObject): RoutineEntry =
    RoutineEntry(
        id = data.getValue("id").jsonPrimitive.content,
        exerciseId = data.text("exerciseId"),
        customName = data.text("customName"),
        orderIndex = data.getValue("orderIndex").jsonPrimitive.int,
        kind = data.text("kind")?.let(LoggingKind::valueOf),
        bodyweight = (data["bodyweight"] as? JsonPrimitive)?.booleanOrNull,
        supersetGroup = data.text("supersetGroup"),
        targetSets = data.number("targetSets"),
        targetReps = data.text("targetReps"),
        targetSetReps = (data["targetSetReps"] as? JsonArray)?.map { it.jsonPrimitive.content },
        targetDurationSeconds = data.number("targetDurationSeconds"),
        targetRestSeconds = data.number("targetRestSeconds"),
        targetWeightKg = data.number("targetWeightKg"),
        targetSetWeightsKg = (data["targetSetWeightsKg"] as? JsonArray)?.map { it.jsonPrimitive.doubleOrNull },
        note = data.text("note"),
        nullFields = data.filterValues { it == JsonNull }.keys,
    )

private fun document(
    fields: Map<String, JsonElement?>,
    nullFields: Set<String> = emptySet(),
): JsonObject =
    JsonObject(
        fields
            .mapNotNull { (key, value) ->
                (value ?: JsonNull.takeIf { key in nullFields })?.let { key to it }
            }.toMap(),
    )

/** Only authored fields are ever emitted, irrespective of which response document was parsed. */
fun routineEntryDocument(entry: RoutineEntry): JsonObject =
    document(
        mapOf(
            "id" to JsonPrimitive(entry.id),
            "exerciseId" to entry.exerciseId?.let(::JsonPrimitive),
            "customName" to entry.customName?.let(::JsonPrimitive),
            "orderIndex" to JsonPrimitive(entry.orderIndex),
            "kind" to entry.kind?.name?.let(::JsonPrimitive),
            "bodyweight" to entry.bodyweight?.let(::JsonPrimitive),
            "supersetGroup" to entry.supersetGroup?.let(::JsonPrimitive),
            "targetSets" to entry.targetSets?.let(::JsonPrimitive),
            "targetReps" to entry.targetReps?.let(::JsonPrimitive),
            "targetSetReps" to entry.targetSetReps?.let { JsonArray(it.map(::JsonPrimitive)) },
            "targetDurationSeconds" to entry.targetDurationSeconds?.let(::JsonPrimitive),
            "targetRestSeconds" to entry.targetRestSeconds?.let(::JsonPrimitive),
            "targetWeightKg" to entry.targetWeightKg?.let(::JsonPrimitive),
            "targetSetWeightsKg" to
                entry.targetSetWeightsKg?.let {
                    JsonArray(
                        it.map { weight ->
                            weight?.let(::JsonPrimitive) ?: JsonNull
                        },
                    )
                },
            "note" to entry.note?.let(::JsonPrimitive),
        ),
        entry.nullFields,
    )

fun routineDocument(draft: RoutineDraft): JsonObject =
    document(
        mapOf(
            "name" to JsonPrimitive(draft.name),
            "description" to draft.description?.let(::JsonPrimitive),
            "placeId" to draft.placeId?.let(::JsonPrimitive),
            "archived" to draft.archived?.let(::JsonPrimitive),
            "exercises" to JsonArray(draft.exercises.map(::routineEntryDocument)),
        ),
    )

/** P3: a picked draft plus the authored per-set marker, never a spread of the mirror row. */
fun toPayload(draft: RoutineDraft): JsonObject =
    JsonObject(routineDocument(draft) + ("perSetTargets" to JsonPrimitive(true)))
