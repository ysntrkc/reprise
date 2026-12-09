package com.reprise.app.routine

import com.reprise.app.data.db.PrefDao
import com.reprise.app.data.db.PrefEntity
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.draftSignature
import com.reprise.core.routine.parseRoutine
import com.reprise.core.routine.routineDocument
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

private fun draftKey(id: String) = "routineDraft.$id"

data class StoredRoutineDraft(
    val values: RoutineDraft,
    val basedOnVersion: Int?,
)

fun restorable(
    stored: StoredRoutineDraft?,
    baseline: RoutineDraft,
    isNew: Boolean,
): Boolean =
    stored != null && isNew == (stored.basedOnVersion == null) &&
        draftSignature(stored.values) != draftSignature(baseline)

/** Device-only editor state; the account wipe clears prefs along with the rest of the mirror. */
class RoutineDraftStore(
    private val prefs: PrefDao,
) {
    suspend fun read(id: String): StoredRoutineDraft? {
        val raw = prefs.observe(draftKey(id)).first() ?: return null
        return runCatching {
            val stored = Json.parseToJsonElement(raw).jsonObject
            val version = stored.getValue("basedOnVersion")
            require(
                version == JsonNull ||
                    (version is JsonPrimitive && !version.isString && version.intOrNull?.let { it >= 0 } == true),
            )
            val values = stored.getValue("values").jsonObject
            validateValues(values)
            val parsed = parseRoutine(values)
            StoredRoutineDraft(
                parsed.copy(
                    description = (values["description"] as? JsonPrimitive)?.content,
                    placeId = (values["placeId"] as? JsonPrimitive)?.content,
                    archived = (values["archived"] as? JsonPrimitive)?.booleanOrNull,
                ),
                (version as? JsonPrimitive)?.intOrNull,
            )
        }.getOrNull()
    }

    suspend fun write(
        id: String,
        values: RoutineDraft,
        basedOnVersion: Int?,
    ) {
        val data =
            JsonObject(
                mapOf(
                    "values" to routineDocument(values),
                    "basedOnVersion" to (basedOnVersion?.let(::JsonPrimitive) ?: JsonNull),
                ),
            )
        prefs.put(PrefEntity(draftKey(id), data.toString()))
    }

    suspend fun clear(id: String) = prefs.delete(draftKey(id))
}

private fun isString(value: JsonElement): Boolean = value is JsonPrimitive && value.isString

private fun isNumber(value: JsonElement): Boolean =
    value is JsonPrimitive && !value.isString && value.doubleOrNull?.isFinite() == true

private fun optional(
    data: JsonObject,
    keys: List<String>,
    accepts: (JsonElement) -> Boolean,
) {
    keys.forEach { key -> data[key]?.let { require(accepts(it)) } }
}

/** Match the web's stored-draft schema; a corrupt preference must not become an editable draft. */
private fun validateValues(values: JsonObject) {
    require(isString(values.getValue("name")))
    optional(values, listOf("description", "placeId"), ::isString)
    optional(values, listOf("archived")) { it is JsonPrimitive && !it.isString && it.booleanOrNull != null }
    val entries = values.getValue("exercises") as JsonArray
    entries.forEach { element ->
        val entry = element.jsonObject
        require(isString(entry.getValue("id")))
        val order = entry.getValue("orderIndex") as JsonPrimitive
        require(!order.isString && order.intOrNull?.let { it >= 0 } == true)
        optional(entry, listOf("exerciseId", "customName", "supersetGroup")) { it == JsonNull || isString(it) }
        optional(entry, listOf("kind", "targetReps", "note"), ::isString)
        optional(entry, listOf("bodyweight")) { it is JsonPrimitive && !it.isString && it.booleanOrNull != null }
        optional(entry, listOf("targetSets", "targetDurationSeconds", "targetRestSeconds", "targetWeightKg")) {
            it ==
                JsonNull ||
                isNumber(it)
        }
        optional(entry, listOf("targetSetReps")) { it is JsonArray && it.all(::isString) }
        optional(entry, listOf("targetSetWeightsKg")) {
            it is JsonArray &&
                it.all { weight -> weight == JsonNull || isNumber(weight) }
        }
    }
}
