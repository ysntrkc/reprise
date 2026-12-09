package com.reprise.app.session.screen

import com.reprise.core.jsString
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SessionExercise
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The List view's words (frames 14–16). Ports of the PWA's `ListView#planned`, its card line, and
 * `ExercisePickerSheet`'s swap note; the date line is frame 14's.
 */

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

private fun plural(
    count: Int,
    noun: String,
) = "$count $noun${if (count == 1) "" else "s"}"

/** "3 × 12 · 20 kg planned": the card line of an exercise with nothing logged. */
fun plannedLine(
    e: SessionExercise,
    unit: WeightUnit,
): String {
    e.targetSetReps?.let { reps ->
        val weights = e.sets.mapNotNull { it.weightKg }
        val weight =
            if (weights.isEmpty()) {
                ""
            } else {
                val min = weights.min()
                val max = weights.max()
                val sign = { kg: Double -> if (e.bodyweight && kg > 0) "+" else "" }
                val figure =
                    if (min == max) {
                        formatWeight(min, unit, signed = e.bodyweight)
                    } else {
                        "${sign(
                            min,
                        )}${jsString(toDisplay(min, unit))}–${sign(max)}${jsString(toDisplay(max, unit))} ${unit.label}"
                    }
                " · $figure"
            }
        return reps.joinToString(" / ").replace('-', '–') + weight + " planned"
    }
    val first = e.sets.firstOrNull()
    val sets =
        e.targetSets?.toString() ?: e.sets.size
            .takeIf { it > 0 }
            ?.toString() ?: "—"
    val duration = e.targetDurationSeconds ?: first?.durationSeconds
    val each =
        when {
            e.kind != LoggingKind.STRENGTH && duration != null -> formatClock(duration.toDouble())
            e.kind == LoggingKind.HOLD -> "—"
            else -> (e.targetReps ?: first?.reps)?.toString() ?: "—"
        }
    val weight = first?.weightKg ?: e.targetWeightKg
    val tail =
        if (e.kind == LoggingKind.HOLD ||
            weight == null
        ) {
            ""
        } else {
            " · ${formatWeight(weight, unit, signed = e.bodyweight)}"
        }
    return "$sets × $each$tail planned"
}

/**
 * "1 of 3 sets · top 50 kg": the card line once a set is logged, counting logged sets only. A hold
 * names its longest instead (frame 18's "best 1:00"); cardio names neither.
 */
fun progressLine(
    e: SessionExercise,
    unit: WeightUnit,
): String {
    val logged = e.sets.filter { it.completed }
    val top = logged.mapNotNull { it.weightKg }.maxOrNull()
    val longest = logged.mapNotNull { it.durationSeconds }.maxOrNull()
    val best =
        when (e.kind) {
            LoggingKind.STRENGTH -> top?.let { " · top ${formatWeight(it, unit)}" }
            LoggingKind.HOLD -> longest?.let { " · best ${formatClock(it.toDouble())}" }
            LoggingKind.CARDIO -> null
        }
    val noun = if (e.sets.size == 1) "set" else "sets"
    return "${logged.size} of ${e.sets.size} $noun" + best.orEmpty()
}

/** "Fri 14 Nov, 18:05": the day logged and, once started, the start in [zone]. */
fun sessionDateLine(
    performedOn: String,
    startedAt: String?,
    zone: ZoneId,
): String {
    val day = DAY.format(LocalDate.parse(performedOn))
    val start = startedAt?.let { TIME.format(Instant.parse(it).atZone(zone)) } ?: return day
    return "$day, $start"
}

/** Frame 16's note: what a swap keeps under the old exercise and what moves to the new one. */
fun swapNote(
    e: SessionExercise,
    name: String,
): String {
    val logged = e.sets.count { it.completed }
    if (logged == 0) return "Unlogged sets keep their reps and duration; weights are cleared for the new exercise."
    val left = e.sets.size - logged
    val kept =
        if (logged ==
            1
        ) {
            "1 set is logged. It stays under $name"
        } else {
            "$logged sets are logged. They stay under $name"
        }
    val moved =
        when (left) {
            0 -> "the new exercise starts with no sets."
            1 -> "the 1 set left moves to the new exercise, without weights."
            else -> "the ${plural(left, "set")} left move to the new exercise, without weights."
        }
    return "$kept, and $moved"
}
