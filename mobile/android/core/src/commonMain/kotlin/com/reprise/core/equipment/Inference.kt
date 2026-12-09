package com.reprise.core.equipment

import com.reprise.core.boolean
import com.reprise.core.jsRound
import com.reprise.core.lenient
import com.reprise.core.number
import com.reprise.core.objects
import com.reprise.core.string
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * What a place has shown about one exercise's weights. Port of
 * `web/src/features/equipment/inference.ts`. Gaps are taken in integer grams: float subtraction does
 * not land on tenths (`20.2 - 20.1` is `0.09999999999999787`), and the gap feeds a suggested weight.
 */

/**
 * How many sessions before the app suggests anything: one more session of silence costs less than a
 * confident wrong chip.
 */
const val SESSION_FLOOR = 3

sealed interface ExerciseKey {
    data class ById(
        val exerciseId: String,
    ) : ExerciseKey

    data class ByName(
        val customName: String,
    ) : ExerciseKey
}

data class Observed(
    /** Distinct working weights logged here, ascending: the solid chips. */
    val weights: List<Double>,
    /** Least positive gap between consecutive weights; null when only one weight was ever used. */
    val smallestJumpKg: Double?,
    val rangeKg: Pair<Double, Double>,
    val sessions: Int,
)

private fun toGrams(kg: Double): Double = jsRound(kg * 1000)

/** The least gap between ascending weights, in kg through grams, or null for a single weight. */
internal fun smallestJumpKg(ascending: List<Double>): Double? =
    ascending
        .map(::toGrams)
        .zipWithNext { a, b -> b - a }
        .minOrNull()
        ?.div(1000)

private class SeenExercise(
    val exerciseId: String?,
    val customName: String?,
    val bodyweight: Boolean?,
    val sets: List<JsonObject>,
)

private fun readExercises(session: JsonObject): List<SeenExercise> =
    session.objects("exercises").map {
        SeenExercise(it.string("exerciseId"), it.string("customName"), it.boolean("bodyweight"), it.objects("sets"))
    }

private fun SeenExercise.matches(key: ExerciseKey): Boolean =
    when (key) {
        is ExerciseKey.ById -> exerciseId == key.exerciseId
        is ExerciseKey.ByName -> (customName ?: "").lowercase() == key.customName.lowercase()
    }

/** One session's working weights for the exercise here, or null when the document does not read. */
private fun workingWeights(
    session: JsonObject,
    placeId: String,
    key: ExerciseKey,
    perHand: Boolean,
): List<Double>? =
    lenient {
        val place = session.string("placeId")
        val exercises = readExercises(session)
        // Every set is read before any is used, so a malformed one refuses the document as zod does.
        val sets =
            exercises.map { exercise ->
                exercise to
                    exercise.sets.map { set ->
                        val weight = set.number("weightKg")
                        val hands = if (perHand && set["perSide"] != JsonPrimitive(true)) 2 else 1
                        weight?.div(hands) to set.string("setType")
                    }
            }
        if (place != placeId) return@lenient emptyList()
        sets
            .filter { (exercise, _) -> exercise.matches(key) && exercise.bodyweight != true }
            .flatMap { it.second }
            .filter { (weight, type) -> type != "WARMUP" && weight != null && weight > 0 }
            .map { it.first!! }
    }

/**
 * The figures the "Inferred, not entered" card shows, keyed on (place, exercise) and nothing else: a
 * new exercise at a familiar gym gets nothing, by design. [sessions] are workout session documents.
 */
fun observeLadder(
    sessions: List<JsonObject>,
    placeId: String,
    key: ExerciseKey,
    perHand: Boolean = false,
): Observed? {
    val weights = linkedSetOf<Double>()
    var count = 0
    for (session in sessions) {
        val found = workingWeights(session, placeId, key, perHand).orEmpty()
        if (found.isEmpty()) continue
        count += 1
        weights += found
    }
    if (count < SESSION_FLOOR || weights.isEmpty()) return null
    val ascending = weights.sorted()
    return Observed(ascending, smallestJumpKg(ascending), ascending.first() to ascending.last(), count)
}
