package com.reprise.core.session

/*
 * The superset adjacency rule: adjacent entries (by `orderIndex`) sharing a `supersetGroup` form one
 * unit. Port of `web/src/lib/supersets.ts`; the server applies the same rule (`SupersetGroups`).
 */

interface Groupable<T : Groupable<T>> {
    val orderIndex: Int
    val supersetGroup: String?

    fun withSupersetGroup(group: String?): T
}

data class ExerciseGroup<T : Groupable<T>>(
    /** Null for an exercise that stands alone. */
    val supersetGroup: String?,
    val exercises: List<T>,
)

/**
 * Display units in order. Two entries with one key and something between them are two units, and a
 * null key never joins anything. Callers renumber `orderIndex` densely first.
 */
fun <T : Groupable<T>> groupAdjacent(exercises: List<T>): List<ExerciseGroup<T>> {
    val groups = mutableListOf<ExerciseGroup<T>>()
    for (exercise in exercises.sortedBy { it.orderIndex }) {
        val previous = groups.lastOrNull()
        if (previous != null && exercise.supersetGroup != null && previous.supersetGroup == exercise.supersetGroup) {
            groups[groups.lastIndex] = previous.copy(exercises = previous.exercises + exercise)
        } else {
            groups += ExerciseGroup(exercise.supersetGroup, listOf(exercise))
        }
    }
    return groups
}

/**
 * Clears every key no adjacent neighbour shares: a superset of one is not a superset. The server does
 * this on every write, and the mirror is written with the queued payload, so the client must too.
 */
fun <T : Groupable<T>> clearDangling(exercises: List<T>): List<T> =
    groupAdjacent(exercises).flatMap { group ->
        val only = group.exercises.singleOrNull()
        if (only?.supersetGroup != null) listOf(only.withSupersetGroup(null)) else group.exercises
    }

fun <T : Groupable<T>> isLinkedAt(
    exercises: List<T>,
    gap: Int,
): Boolean {
    val before = exercises.getOrNull(gap) ?: return false
    val after = exercises.getOrNull(gap + 1) ?: return false
    return before.supersetGroup != null && before.supersetGroup == after.supersetGroup
}

private fun <T : Groupable<T>> runAround(
    exercises: List<T>,
    gap: Int,
): IntRange {
    var lo = gap
    while (lo > 0 && isLinkedAt(exercises, lo - 1)) lo--
    var hi = gap + 1
    while (hi + 1 < exercises.size && isLinkedAt(exercises, hi)) hi++
    return lo..hi
}

fun <T : Groupable<T>> linkAt(
    exercises: List<T>,
    gap: Int,
    mint: () -> String,
): List<T> {
    if (gap !in exercises.indices || gap + 1 !in exercises.indices || isLinkedAt(exercises, gap)) return exercises
    val run = runAround(exercises, gap)
    val key = exercises[run.first].supersetGroup ?: exercises[run.last].supersetGroup ?: mint()
    return exercises.mapIndexed { index, entry -> if (index in run) entry.withSupersetGroup(key) else entry }
}

fun <T : Groupable<T>> unlinkAt(
    exercises: List<T>,
    gap: Int,
    mint: () -> String,
): List<T> {
    if (!isLinkedAt(exercises, gap)) return exercises
    val hi = runAround(exercises, gap).last
    val key = mint()
    return clearDangling(
        exercises.mapIndexed { index, entry ->
            if (index in
                gap + 1..hi
            ) {
                entry.withSupersetGroup(key)
            } else {
                entry
            }
        },
    )
}
