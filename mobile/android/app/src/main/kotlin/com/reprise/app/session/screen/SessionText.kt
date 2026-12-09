package com.reprise.app.session.screen

import com.reprise.core.exercise.LastTime
import com.reprise.core.exercise.setLabel
import com.reprise.core.jsString
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RestDefaults
import com.reprise.core.session.SessionExercise
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The Focus screen's words. Rules are the PWA's `FocusExercise` (prescription line), `SetLedger`
 * (summary), `SessionPage` (superset line) and `SessionClock`.
 */

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

private fun clock(seconds: Int) = formatClock(seconds.toDouble())

/** "4 × 5 · rest 2:00", " after the pair" in a superset; null when the exercise states no target. */
fun prescriptionLine(
    exercise: SessionExercise,
    defaults: RestDefaults,
): String? {
    val duration = exercise.targetDurationSeconds
    val timed = exercise.kind != LoggingKind.STRENGTH && duration != null
    val nothing =
        exercise.targetSets == null && exercise.targetReps == null && exercise.targetSetReps == null &&
            !timed && exercise.targetWeightKg == null
    if (nothing) return null
    val sets = exercise.targetSets?.toString() ?: "—"
    val repsAndTime =
        when {
            exercise.targetSetReps != null -> exercise.targetSetReps!!.joinToString(" / ").replace('-', '–')
            timed && exercise.targetReps != null -> "$sets × ${exercise.targetReps} · ${clock(duration!!)}"
            timed -> "$sets × ${clock(duration!!)}"
            else -> "$sets × ${exercise.targetReps ?: "—"}"
        }
    val rest =
        exercise.targetRestSeconds
            ?: exercise.sets.firstOrNull { !it.completed }?.restSeconds
            ?: exercise.sets.firstOrNull()?.restSeconds
            ?: defaults.betweenSets
    val restText = rest?.let { " · rest ${clock(it)}" }.orEmpty()
    return repsAndTime + restText + if (exercise.supersetGroup == null) "" else " after the pair"
}

/** "82.5 kg · 5 reps", "600 s · 2.4 km · 22 RPM", "—". */
fun ledgerSummary(
    set: ExerciseSet,
    unit: WeightUnit,
): String =
    listOfNotNull(
        set.weightKg?.let { formatWeight(it, unit) },
        set.reps?.let { "$it reps" },
        set.durationSeconds?.let { "$it s" },
        set.distanceKm?.let { "${jsString(it)} km" },
        set.rpm?.let { "$it RPM" },
    ).joinToString(" · ").ifEmpty { "—" }

/** "Last time · 11 Nov: 80×5 · 80×5"; null when nothing was logged then. */
fun lastTimeLine(
    last: LastTime?,
    unit: WeightUnit,
): String? {
    if (last == null || last.sets.isEmpty()) return null
    val day = DAY_MONTH.format(LocalDate.parse(last.performedOn))
    return "Last time · $day: " + last.sets.joinToString(" · ") { setLabel(it.set, it.kind, unit, compact = true) }
}

fun supersetLine(
    memberIndex: Int,
    members: Int,
    lastHeading: String,
) = "Superset · ${memberIndex + 1} of $members · rest after $lastHeading"

/** Time since the session started, never negative; null before it has started. */
fun workoutClock(
    startedAt: String?,
    nowMs: Long,
): String? {
    val start =
        startedAt?.let {
            java.time.Instant
                .parse(it)
                .toEpochMilli()
        } ?: return null
    return clock(((nowMs - start) / 1000).coerceAtLeast(0).toInt())
}

/** A count field: whole numbers only, empty is none. */
fun wholeOf(text: String): Int? = text.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()

/** A decimal field: a comma reads as the point, as the PWA's `parseValue`. */
fun decimalOf(text: String): Double? =
    text
        .trim()
        .replace(',', '.')
        .takeIf { it.isNotEmpty() }
        ?.toDoubleOrNull()
        ?.takeIf { it.isFinite() }

/** "10:00" or plain seconds; seconds past 59 after a colon are no time. */
fun secondsOf(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size == 1) return wholeOf(parts[0])
    if (parts.size != 2) return null
    val minutes = wholeOf(parts[0]) ?: return null
    val seconds = wholeOf(parts[1])?.takeIf { it < 60 } ?: return null
    return minutes * 60 + seconds
}
