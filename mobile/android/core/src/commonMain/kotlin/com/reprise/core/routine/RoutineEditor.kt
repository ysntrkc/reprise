package com.reprise.core.routine

import com.reprise.core.session.LoggingKind
import com.reprise.core.session.clearDangling
import com.reprise.core.session.groupAdjacent
import kotlin.math.floor

private fun nonNegativeInteger(value: Double?): Double? = value?.takeIf { it.isFinite() && it >= 0 && floor(it) == it }

private fun text(value: String?): String? = value?.takeIf { it.trim().isNotEmpty() }

private fun weight(value: Double?): Double? {
    if (value == null || !value.isFinite() || value < 0 || value > 9999.99) return null
    return floor(value * 100 + 0.5) / 100
}

fun sanitizeExercise(entry: RoutineEntry): RoutineEntry {
    val sets = sanitizeSets(entry)
    return sets.copy(
        targetSets = nonNegativeInteger(sets.targetSets),
        targetReps = text(sets.targetReps),
        targetDurationSeconds = nonNegativeInteger(entry.targetDurationSeconds)?.takeIf { it > 0 },
        targetRestSeconds = nonNegativeInteger(entry.targetRestSeconds),
        targetWeightKg = weight(sets.targetWeightKg),
        note = text(entry.note),
        nullFields =
            sets.nullFields -
                setOf(
                    "targetSets",
                    "targetReps",
                    "targetDurationSeconds",
                    "targetRestSeconds",
                    "targetWeightKg",
                    "note",
                ),
    )
}

/** sanitizeExercise invokes resizeSets for existing per-set arrays, including uniform collapse. */
private fun sanitizeSets(entry: RoutineEntry): RoutineEntry {
    if ((entry.kind ?: LoggingKind.STRENGTH) != LoggingKind.STRENGTH) {
        return entry.copy(
            targetSetReps = null,
            targetSetWeightsKg = null,
            nullFields =
                entry.nullFields - setOf("targetSetReps", "targetSetWeightsKg"),
        )
    }
    val count = entry.targetSetReps?.size ?: entry.targetSetWeightsKg?.size ?: return entry
    return resizeSets(
        entry.copy(
            targetSetWeightsKg = entry.targetSetWeightsKg?.map(::weight),
            nullFields = entry.nullFields - "targetSetWeightsKg",
        ),
        count,
    )
}

class InvalidRoutinePlaceIdException(
    override val message: String,
) : IllegalArgumentException(message)

fun sanitizeRoutine(draft: RoutineDraft): RoutineDraft {
    val place = draft.placeId?.trim()?.takeIf { it.isNotEmpty() }
    if (place != null &&
        !Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$").matches(place)
    ) {
        throw InvalidRoutinePlaceIdException("Not a place id: $place")
    }
    return draft.copy(placeId = place)
}

fun withOrderIndex(draft: RoutineDraft): RoutineDraft {
    val ordered = draft.exercises.mapIndexed { index, entry -> sanitizeExercise(entry).copy(orderIndex = index) }
    return sanitizeRoutine(draft).copy(exercises = clearDangling(ordered))
}

fun reorderExercises(
    entries: List<RoutineEntry>,
    from: Int,
    to: Int,
    byBlock: Boolean = false,
): List<RoutineEntry> {
    val blocks = if (byBlock) routineBlocks(entries) else entries.map(::listOf)
    val moved = blocks.getOrNull(from) ?: return entries
    if (to !in blocks.indices) return entries
    val result =
        blocks.toMutableList().apply {
            removeAt(from)
            add(to, moved)
        }
    return clearDangling(result.flatten().mapIndexed { index, entry -> entry.copy(orderIndex = index) })
}

// A key reused in separated runs must not join those runs when moved next to each other.
private fun routineBlocks(entries: List<RoutineEntry>): List<List<RoutineEntry>> {
    val blocks = groupAdjacent(entries)
    val keys = blocks.mapNotNull { it.supersetGroup }.groupingBy { it }.eachCount()
    return blocks.map { block ->
        val members = block.exercises
        if ((keys[block.supersetGroup] ?: 0) > 1) {
            members.map { it.copy(supersetGroup = members.first().id.takeIf { members.size > 1 }) }
        } else {
            members
        }
    }
}

fun removeExerciseAt(
    entries: List<RoutineEntry>,
    index: Int,
): List<RoutineEntry> {
    val kept = entries.filterIndexed { position, _ -> position != index }
    return clearDangling(kept.mapIndexed { position, entry -> entry.copy(orderIndex = position) })
}

fun copyName(name: String): String = name.take(113) + " (copy)"

fun duplicateRoutine(
    draft: RoutineDraft,
    mint: () -> String,
): RoutineDraft =
    draft.copy(name = copyName(draft.name), archived = false, exercises = draft.exercises.map { it.copy(id = mint()) })
