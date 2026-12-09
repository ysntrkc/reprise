package com.reprise.core.exercise

import com.reprise.core.session.LoggingKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class ExerciseDraft(
    val name: String,
    val defaultKind: LoggingKind,
    val force: String? = null,
    val level: String? = null,
    val mechanic: String? = null,
    val equipment: String? = null,
    val category: String? = null,
    val primaryMuscles: List<String> = emptyList(),
    val secondaryMuscles: List<String> = emptyList(),
    val instructions: List<String> = emptyList(),
)

private fun ExerciseDraft.texts() =
    listOf("force" to force, "level" to level, "mechanic" to mechanic, "equipment" to equipment, "category" to category)

private fun ExerciseDraft.lists() =
    listOf("primaryMuscles" to primaryMuscles, "secondaryMuscles" to secondaryMuscles, "instructions" to instructions)

/** Creation drops blanks but preserves the original nonblank text, as withoutBlanks does. */
fun createBody(draft: ExerciseDraft): JsonObject =
    buildJsonObject {
        if (jsTrim(draft.name).isNotEmpty()) put("name", draft.name)
        put("defaultKind", draft.defaultKind.name)
        for ((key, value) in draft.texts()) {
            if (value != null && jsTrim(value).isNotEmpty()) put(key, value)
        }
        for ((key, value) in draft.lists()) {
            if (value.isNotEmpty()) put(key, JsonArray(value.map(::JsonPrimitive)))
        }
    }

/** An edit sends empty lists and clearFields so emptied inputs really clear the server's values. */
fun updateBody(draft: ExerciseDraft): JsonObject =
    buildJsonObject {
        put("name", draft.name)
        put("defaultKind", draft.defaultKind.name)
        for ((key, value) in draft.lists()) put(key, JsonArray(value.map(::JsonPrimitive)))
        val clearFields = mutableListOf<JsonPrimitive>()
        for ((key, value) in draft.texts()) {
            val trimmed = value?.let(::jsTrim)
            if (trimmed.isNullOrEmpty()) clearFields.add(JsonPrimitive(key)) else put(key, trimmed)
        }
        if (clearFields.isNotEmpty()) put("clearFields", JsonArray(clearFields))
    }
