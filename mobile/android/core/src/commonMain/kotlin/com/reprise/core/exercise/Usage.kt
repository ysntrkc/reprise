package com.reprise.core.exercise

import com.reprise.core.jsString
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import kotlinx.serialization.Serializable

/*
 * What the user has logged, per exercise: the picker's Recent list and use counts, and the last
 * time an exercise was done. Port of `web/src/features/exercise/usage.ts`.
 */

private fun newestFirst(entries: List<HistoryItem>) =
    entries.sortedWith(compareByDescending<HistoryItem> { it.draft.performedOn }.thenByDescending { it.id })

/** The last [limit] distinct catalogue exercises across the sessions, newest first. */
fun recentExerciseIds(
    entries: List<HistoryItem>,
    limit: Int,
): List<String> =
    newestFirst(entries)
        .flatMap { entry ->
            entry.draft.exercises
                .sortedBy { it.orderIndex }
                .mapNotNull { it.exerciseId }
        }.distinct()
        .take(limit)

@Serializable
data class ExerciseUsage(
    /** Newest first. */
    val ids: List<String>,
    /** The day of the newest session holding the exercise. */
    val lastDone: Map<String, String>,
    /** Sessions holding the exercise, each counted once. */
    val sessions: Map<String, Int>,
)

/** Catalogue exercises the user has logged: newest first, when last, and in how many sessions. */
fun exerciseUsage(entries: List<HistoryItem>): ExerciseUsage {
    val lastDone = linkedMapOf<String, String>()
    val sessions = linkedMapOf<String, Int>()
    for ((_, _, draft) in entries) {
        for (id in draft.exercises.mapNotNull { it.exerciseId }.distinct()) {
            sessions[id] = (sessions[id] ?: 0) + 1
            val seen = lastDone[id]
            if (seen == null || draft.performedOn > seen) lastDone[id] = draft.performedOn
        }
    }
    return ExerciseUsage(recentExerciseIds(entries, Int.MAX_VALUE), lastDone, sessions)
}

/** A set as last logged, with its entry's kind. */
data class LastSet(
    val set: ExerciseSet,
    val kind: LoggingKind,
)

data class LastTime(
    val performedOn: String,
    val placeId: String?,
    val sets: List<LastSet>,
)

/** "80 kg × 5", or "80×5" where there is no room; timed and cardio sets show their time. */
fun setLabel(
    set: ExerciseSet,
    kind: LoggingKind,
    unit: WeightUnit,
    compact: Boolean = false,
): String {
    if (kind != LoggingKind.STRENGTH) return set.durationSeconds?.let { "$it s" } ?: "—"
    val reps = set.reps?.toString() ?: set.repsLabel ?: "—"
    val weight = set.weightKg
    if (compact) return "${weight?.let { jsString(toDisplay(it, unit)) } ?: "BW"}×$reps"
    return "${weight?.let { formatWeight(it, unit) } ?: "BW"} × $reps"
}

/** The done working sets of the newest completed session holding the exercise. */
fun lastTimeFor(
    entries: List<HistoryItem>,
    exerciseId: String,
): LastTime? {
    for ((_, _, draft) in newestFirst(entries)) {
        if (draft.status != SessionStatus.COMPLETED) continue
        val matching = draft.exercises.filter { it.exerciseId == exerciseId }
        if (matching.isEmpty()) continue
        val sets =
            matching
                .sortedBy { it.orderIndex }
                .flatMap { exercise -> exercise.sets.sortedBy { it.setIndex }.map { LastSet(it, exercise.kind) } }
                .filter { it.set.completed && it.set.setType != SetType.WARMUP }
        return LastTime(draft.performedOn, draft.placeId, sets)
    }
    return null
}
