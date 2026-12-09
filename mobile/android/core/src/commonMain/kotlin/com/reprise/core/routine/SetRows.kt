package com.reprise.core.routine

import kotlin.math.floor

data class SetRows(
    val reps: List<String>,
    val weights: List<Double?>,
)

fun rowsOf(entry: RoutineEntry): SetRows {
    val stored = entry.targetSets
    val count =
        entry.targetSetReps?.size ?: entry.targetSetWeightsKg?.size
            ?: if (stored != null && stored.isFinite() && stored > 0 &&
                floor(stored) == stored
            ) {
                minOf(stored, 100.0).toInt()
            } else {
                1
            }
    val weight = entry.targetWeightKg?.takeIf { it.isFinite() }
    return SetRows(
        entry.targetSetReps ?: List(count) { entry.targetReps ?: "" },
        entry.targetSetWeightsKg ?: List(count) { weight },
    )
}

fun <T> commitCell(
    column: List<T>,
    index: Int,
    value: T,
    isEmpty: (T) -> Boolean,
): List<T> {
    val othersEmpty = column.withIndex().all { (position, current) -> position == index || isEmpty(current) }
    return column.mapIndexed { position, current ->
        if (position == index ||
            (othersEmpty && !isEmpty(value))
        ) {
            value
        } else {
            current
        }
    }
}

fun entryFromRows(
    entry: RoutineEntry,
    rows: SetRows,
    countEdited: Boolean,
): RoutineEntry {
    val next =
        resizeSets(
            entry.copy(
                targetSetReps = rows.reps,
                targetSetWeightsKg = rows.weights,
                nullFields = entry.nullFields - setOf("targetSetReps", "targetSetWeightsKg"),
            ),
            rows.reps.size,
        )
    return if (!countEdited && next.targetSetReps == null && next.targetSetWeightsKg == null) {
        next.copy(
            targetSets = entry.targetSets,
            nullFields =
                (next.nullFields - "targetSets") + entry.nullFields.filter { it == "targetSets" },
        )
    } else {
        next
    }
}

fun missingRepsSet(entry: RoutineEntry): Int? {
    val index = entry.targetSetReps?.indexOfFirst { it.trim().isEmpty() } ?: -1
    return if (index < 0) null else index + 1
}
