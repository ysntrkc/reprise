package com.reprise.core.routine

import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SetType
import com.reprise.core.session.clearDangling

/** Java Character.isWhitespace, including separators but excluding the three no-break spaces. */
fun isJavaWhitespace(codeUnit: Int): Boolean =
    codeUnit in 0x0009..0x000d || codeUnit in 0x001c..0x001f ||
        codeUnit == 0x0020 || codeUnit == 0x1680 || codeUnit in 0x2000..0x2006 ||
        codeUnit in 0x2008..0x200a || codeUnit == 0x2028 || codeUnit == 0x2029 ||
        codeUnit == 0x205f || codeUnit == 0x3000

fun stripJava(value: String): String = value.trim { isJavaWhitespace(it.code) }

fun defaultRoutineName(session: Session): String {
    val note = stripJava(session.note ?: "")
    return if (note.isNotEmpty()) note.take(120) else "Session of ${session.performedOn}"
}

private fun <T> modal(values: List<T>): T? {
    val counts = linkedMapOf<T, Int>()
    values.forEach { counts[it] = (counts[it] ?: 0) + 1 }
    return counts.maxByOrNull { it.value }?.key
}

private fun legacyTargetReps(sets: List<ExerciseSet>): String? {
    val reps = sets.mapNotNull { it.reps }
    if (reps.isNotEmpty()) {
        val min = reps.min()
        val max = reps.max()
        return if (min == max) min.toString() else "$min-$max"
    }
    return modal(sets.mapNotNull { it.repsLabel })
}

/** Raw composition has no minted identity; callers mint only after ordering the entries. */
fun composeEntry(entry: SessionExercise): RoutineEntry {
    val eligible = entry.sets.filter { it.setType != SetType.WARMUP }
    val elements =
        eligible.map { set ->
            set.reps?.toString() ?: set.repsLabel?.takeIf { stripJava(it).isNotEmpty() }
        }
    val perSet = entry.kind == LoggingKind.STRENGTH && eligible.isNotEmpty() && elements.all { it != null }
    val varied = perSet && elements.any { it != elements.first() }
    return RoutineEntry(
        id = "",
        exerciseId = entry.exerciseId,
        customName = entry.customName,
        orderIndex = entry.orderIndex,
        kind = entry.kind,
        bodyweight = entry.bodyweight,
        supersetGroup = entry.supersetGroup,
        targetSets = eligible.size.takeIf { it > 0 }?.toDouble(),
        targetReps =
            if (varied) {
                null
            } else if (perSet) {
                elements.first()
            } else {
                legacyTargetReps(eligible)
            },
        targetSetReps = if (varied) elements.map { checkNotNull(it) } else null,
        targetRestSeconds = modal(eligible.mapNotNull { it.restSeconds })?.toDouble(),
        note = entry.note,
        nullFields = setOf("exerciseId", "supersetGroup"),
    )
}

/** The server contract pins raw session order and keys; normalization belongs to the client step. */
fun composeFromSession(
    session: Session,
    name: String?,
): RoutineDraft =
    RoutineDraft(
        name = name ?: defaultRoutineName(session),
        placeId = session.placeId,
        exercises = session.exercises.map(::composeEntry),
    )

fun routineFromSession(
    session: Session,
    name: String,
    mint: () -> String,
): RoutineDraft {
    val composed = composeFromSession(session, name)
    val entries =
        composed.exercises.sortedBy { it.orderIndex }.mapIndexed { index, entry ->
            entry.copy(id = mint(), orderIndex = index)
        }
    return composed.copy(exercises = clearDangling(entries))
}
