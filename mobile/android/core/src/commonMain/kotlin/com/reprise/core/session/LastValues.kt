package com.reprise.core.session

import com.reprise.core.MirrorRow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/*
 * The sets an exercise's last completed session logged. Port of `web/src/features/session/lastValues.ts`.
 * Documents are read loosely, as the web reads them: a field of the wrong type is absent.
 */

@Serializable
data class EligibleSet(
    val reps: Int?,
    val repsLabel: String?,
    val weightKg: Double?,
    val perSide: Boolean,
    val restSeconds: Int?,
)

internal fun JsonObject.asNumber(key: String): Double? =
    (this[key] as? JsonPrimitive)
        ?.takeUnless {
            it.isString
        }?.doubleOrNull

// A fractional count reads as absent: the server stores sets, reps and seconds as smallint.
internal fun JsonObject.asInt(key: String): Int? = asNumber(key)?.takeIf { it == floor(it) }?.toInt()

internal fun JsonObject.asString(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.isTrue(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true

internal fun JsonObject.objectList(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

/** `String(value)` for the dates rows sort by: a missing date sorts as "undefined", as in the web. */
private fun sortText(value: JsonElement?): String =
    when (value) {
        null -> "undefined"
        is JsonNull -> "null"
        is JsonPrimitive -> value.content
        else -> "[object Object]"
    }

/**
 * The live non-warm-up sets of the exercise's **last completed** session, in (order, set) order: the
 * set the server's `/last-values` ranks over. An exercise logged twice there contributes both entries.
 */
fun eligibleSetsFor(
    sessions: List<MirrorRow>,
    exerciseId: String,
): List<EligibleSet> {
    val mostRecent =
        sessions
            .filter { it.data.asString("status") == "COMPLETED" }
            .filter { row -> row.data.objectList("exercises").any { it.asString("exerciseId") == exerciseId } }
            .sortedWith(compareByDescending<MirrorRow> { sortText(it.data["performedOn"]) }.thenByDescending { it.id })
            .firstOrNull() ?: return emptyList()
    return mostRecent.data
        .objectList("exercises")
        .filter { it.asString("exerciseId") == exerciseId }
        .sortedBy { it.asNumber("orderIndex") ?: 0.0 }
        .flatMap { entry ->
            entry.objectList("sets").filter { it.asString("setType") != "WARMUP" }.sortedBy {
                it.asNumber("setIndex")
                    ?: 0.0
            }
        }.map {
            EligibleSet(
                it.asInt("reps"),
                it.asString("repsLabel"),
                it.asNumber("weightKg"),
                it.isTrue("perSide"),
                it.asInt("restSeconds"),
            )
        }
}

/** One entry per requested id, empty where there is no history, so callers never branch on absent. */
fun lastValuesByExercise(
    sessions: List<MirrorRow>,
    exerciseIds: List<String>,
): Map<String, List<EligibleSet>> = exerciseIds.associateWith { eligibleSetsFor(sessions, it) }
