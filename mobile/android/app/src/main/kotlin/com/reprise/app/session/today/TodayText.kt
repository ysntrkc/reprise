package com.reprise.app.session.today

import com.reprise.app.settings.waitingText
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.sessionTotals
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * The words on Today (frame 01), the start sheet (02) and the guard (03). Rules are the PWA's
 * `RoutinesPage` and `StartSheet`; the wording is the frames'.
 */

private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")

// The web's en-GB "Tue 6 Oct": the stored calendar date, shown as written.
private val SHORT_DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

fun counted(
    count: Int,
    one: String,
    many: String,
) = "$count ${if (count == 1) one else many}"

/** The PWA's `relativeDate`: never negative, so a day ahead of the phone's clock is still today. */
fun relativeDay(
    day: String,
    today: LocalDate,
): String {
    val days = ChronoUnit.DAYS.between(LocalDate.parse(day), today).coerceAtLeast(0)
    return when (days) {
        0L -> "today"
        1L -> "yesterday"
        else -> "$days days ago"
    }
}

/** Frame 01's line in the app bar; null when there is nothing to say. */
fun statusLine(
    online: Boolean,
    waiting: Int,
): String? =
    when {
        !online && waiting > 0 -> "Offline · ${waitingText(waiting)}"
        !online -> "Offline"
        waiting > 0 -> waitingText(waiting)
        else -> null
    }

private fun localTime(
    stamp: String,
    zone: ZoneId,
) = HOUR_MINUTE.format(Instant.parse(stamp).atZone(zone))

fun startedLine(
    startedAt: String?,
    zone: ZoneId,
) = "In progress · started ${startedAt?.let { localTime(it, zone) } ?: "—"}"

fun formatDay(day: String): String = SHORT_DAY.format(LocalDate.parse(day))

/** Frame 03's body. [startName] is the routine about to start; null for an empty session. */
fun guardBody(
    open: Session,
    startName: String?,
    today: LocalDate,
    zone: ZoneId,
): String {
    val day =
        open.startedAt?.let {
            Instant
                .parse(it)
                .atZone(zone)
                .toLocalDate()
                .toString()
        } ?: open.performedOn
    val words =
        when (val relative = relativeDay(day, today)) {
            "today", "yesterday" -> relative
            else -> "on ${formatDay(day)}"
        }
    val time = open.startedAt?.let { " at ${localTime(it, zone)}" }.orEmpty()
    val sets = counted(sessionTotals(open).sets, "set", "sets")
    return "Started $words$time, with $sets logged. You can carry on with it, or start " +
        "${startName ?: "an empty session"} as well; both stay in History."
}

private fun dashed(text: String) = text.replace('-', '–')

/** "3 × 5", "12 / 10 / 8–10", "2 × 0:45 hold": the routine's plan, else what was composed. */
fun previewTarget(exercise: SessionExercise): String {
    val first = exercise.sets.firstOrNull()
    val count = exercise.targetSets ?: exercise.sets.size
    val target =
        when {
            exercise.kind != LoggingKind.STRENGTH -> {
                val seconds = exercise.targetDurationSeconds ?: first?.durationSeconds
                val time = seconds?.let { formatClock(it.toDouble()) } ?: "—"
                "$count × $time" + if (exercise.kind == LoggingKind.HOLD) " hold" else ""
            }

            exercise.targetSetReps != null -> {
                dashed(exercise.targetSetReps!!.joinToString(" / "))
            }

            else -> {
                "$count × ${dashed(
                    exercise.targetReps?.toString() ?: first?.repsLabel ?: first?.reps?.toString() ?: "—",
                )}"
            }
        }
    return if (exercise.bodyweight) "$target · bodyweight" else target
}

/** The first set's load, signed on bodyweight work: "145 kg", "+5 kg", "—". */
fun previewWeight(
    exercise: SessionExercise,
    unit: WeightUnit,
): String =
    exercise.sets
        .firstOrNull()
        ?.weightKg
        ?.let { formatWeight(it, unit, signed = exercise.bodyweight) } ?: "—"
