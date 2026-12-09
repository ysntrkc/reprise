package com.reprise.app.conflict

import com.reprise.app.session.screen.setLine
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.units.WeightUnit

/** Frame 07's per-set row: "Bench press, set 3", and each copy's own value of it ("—" where it has none). */
data class SetDiff(
    val label: String,
    val local: String,
    val server: String,
)

private class Placed(
    val exercise: SessionExercise,
    val set: ExerciseSet,
    /** 1-based, in the copy's own order. */
    val position: Int,
)

/** Every set in the session's order: exercises by `orderIndex`, sets by `setIndex`. */
private fun placed(session: Session) =
    session.exercises.sortedBy { it.orderIndex }.flatMap { e ->
        e.sets.sortedBy { it.setIndex }.mapIndexed { i, set -> Placed(e, set, i + 1) }
    }

private fun ExerciseSet.values() = listOf(weightKg, reps, durationSeconds, distanceKm, completed)

/** The first set, matched by id, whose logged values differ between the copies; null when none does. */
fun firstDifferingSet(
    local: Session,
    server: Session,
    nameOf: (SessionExercise) -> String,
    unit: WeightUnit,
): SetDiff? {
    val mine = placed(local)
    val theirs = placed(server)
    val theirsById = theirs.associateBy { it.set.id }
    val mineById = mine.associateBy { it.set.id }
    val value = { p: Placed? ->
        p?.let { setLine(it.exercise, it.set, unit) + if (it.set.completed) "" else " · not logged" } ?: "—"
    }
    val label = { p: Placed -> "${nameOf(p.exercise)}, set ${p.position}" }
    mine.firstOrNull { p -> theirsById[p.set.id]?.set?.values() != p.set.values() }?.let { p ->
        return SetDiff(label(p), value(p), value(theirsById[p.set.id]))
    }
    return theirs.firstOrNull { it.set.id !in mineById }?.let { SetDiff(label(it), "—", value(it)) }
}
