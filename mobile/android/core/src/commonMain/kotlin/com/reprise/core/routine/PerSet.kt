package com.reprise.core.routine

fun repsForSet(
    entry: RoutineEntry,
    index: Int,
): String? = if (entry.targetSetReps != null) entry.targetSetReps.getOrNull(index) else entry.targetReps

fun startingWeightForSet(
    entry: RoutineEntry,
    index: Int,
): Double? = if (entry.targetSetWeightsKg != null) entry.targetSetWeightsKg.getOrNull(index) else entry.targetWeightKg

fun entryFigure(entry: RoutineEntry): String {
    entry.targetSetReps?.let { return it.joinToString(" / ").replace('-', '–') }
    val sets = entry.targetSets?.takeIf { it > 0 }
    val count = sets?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
    if (!entry.targetReps.isNullOrEmpty()) return "${count ?: "—"} × ${entry.targetReps.replace('-', '–')}"
    return if (count == null) "—" else "$count ${if (sets == 1.0) "set" else "sets"}"
}

fun resizeSets(
    entry: RoutineEntry,
    count: Int,
): RoutineEntry {
    if (count <= 0) return entry.copy()
    var next = entry.copy(targetSets = count.toDouble(), nullFields = entry.nullFields - "targetSets")
    entry.targetSetReps?.let { values ->
        val reps = List(count) { values.getOrNull(minOf(it, values.lastIndex)) }
        val uniform = reps.all { it == reps.first() }
        next =
            next.copy(
                targetReps = if (uniform) reps.first() else null,
                targetSetReps = if (uniform) null else reps.map { checkNotNull(it) },
                nullFields = next.nullFields - setOf("targetReps", "targetSetReps"),
            )
    }
    entry.targetSetWeightsKg?.let { values ->
        val weights = List(count) { values.getOrNull(minOf(it, values.lastIndex)) }
        val uniform = weights.all { it == weights.first() }
        next =
            next.copy(
                targetWeightKg = if (uniform) weights.first() else null,
                targetSetWeightsKg = if (uniform) null else weights,
                nullFields = next.nullFields - setOf("targetWeightKg", "targetSetWeightsKg"),
            )
    }
    return next
}
