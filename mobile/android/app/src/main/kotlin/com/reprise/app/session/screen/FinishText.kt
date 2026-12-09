package com.reprise.app.session.screen

import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RecordBest
import com.reprise.core.session.RecordHit
import com.reprise.core.session.RecordSummary
import com.reprise.core.session.RecordType
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SetType
import com.reprise.core.session.formatRecordValue
import com.reprise.core.stats.formatClock
import com.reprise.core.stats.formatNumber
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Frames 18–19's words: the record line at log time and the completed session's summary. The PWA's
 * `SessionPage` record status and `SessionSummary`, in the frames' copy.
 */

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

/** The frames' metric names; only "distance" differs from the PWA's ("Farthest"). */
fun recordLabel(type: RecordType): String =
    when (type) {
        RecordType.EST_1RM -> "e1RM"
        RecordType.MAX_WEIGHT -> "top weight"
        RecordType.MAX_VOLUME -> "volume"
        RecordType.MAX_DURATION -> "longest"
        RecordType.MAX_DISTANCE -> "distance"
        RecordType.MAX_REPS -> "reps"
    }

private fun figure(
    best: RecordBest,
    unit: WeightUnit,
) = formatRecordValue(RecordHit(best.type, best.value), unit)

/** Frame 18: "New record · Rowing machine, distance 2.4 km". */
fun recordStatus(
    name: String,
    best: RecordBest,
    unit: WeightUnit,
) = "New record · $name, ${recordLabel(best.type)} ${figure(best, unit)}"

/** The PWA's spoken sentence: units in words, and what the record beat. */
fun recordSpoken(
    name: String,
    best: RecordBest,
    unit: WeightUnit,
): String {
    val metric = if (best.type == RecordType.EST_1RM) "estimated one-rep max" else recordLabel(best.type)
    val value = figure(best, unit).replace(Regex(" kg$"), " kilograms").replace(Regex(" lb$"), " pounds")
    val previous =
        formatRecordValue(RecordHit(best.type, best.previous), unit).replace(Regex(" (kg|lb|km|reps?)$"), "")
    return "New record. $name, $metric $value, up from $previous."
}

/** Frame 19's record row: "Bench press · e1RM 96 kg · also top weight, volume". */
fun summaryRecordLine(
    name: String,
    record: RecordSummary,
    unit: WeightUnit,
): String {
    val figure = formatRecordValue(RecordHit(record.type, record.value), unit)
    val also = if (record.also.isEmpty()) "" else " · also ${record.also.joinToString(", ") { recordLabel(it) }}"
    return "$name · ${recordLabel(record.type)} $figure$also"
}

/** "Completed today at 19:10", in the phone's [zone]. */
fun completedLine(
    completedAt: String?,
    now: Instant,
    zone: ZoneId,
): String {
    val at = completedAt?.let { Instant.parse(it).atZone(zone) } ?: return "Completed"
    val today = now.atZone(zone).toLocalDate()
    val day =
        when (at.toLocalDate()) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> DAY.format(at)
        }
    return "Completed $day at ${TIME.format(at)}"
}

/** One logged set as frame 19 writes it: "82.5 kg × 5", "1:00", "10:00 2.4 km". */
private fun token(
    e: SessionExercise,
    weightKg: Double?,
    reps: Int?,
    durationSeconds: Int?,
    distanceKm: Double?,
    unit: WeightUnit,
): String {
    if (e.kind != LoggingKind.STRENGTH) {
        val parts =
            listOfNotNull(
                durationSeconds?.let { formatClock(it.toDouble()) },
                distanceKm?.let { "${formatNumber(it)} km" },
            )
        return parts.joinToString(" ").ifEmpty { "—" }
    }
    val weight = weightKg?.let { formatWeight(it, unit, signed = e.bodyweight) }
    return when {
        weight != null && reps != null -> "$weight × $reps"
        weight != null -> weight
        reps != null -> "$reps reps"
        else -> "—"
    }
}

/** One set as frame 19 writes it; the conflict sheet's per-set line (frame 07) reads the same way. */
internal fun setLine(
    e: SessionExercise,
    set: ExerciseSet,
    unit: WeightUnit,
) = token(e, set.weightKg, set.reps, set.durationSeconds, set.distanceKm, unit)

/** Frame 19's line for an exercise: equal sets folded ("4 × 82.5 kg × 5"), one weight named once. */
fun exerciseShorthand(
    e: SessionExercise,
    unit: WeightUnit,
): String {
    val logged = e.sets.filter { it.completed && it.setType != SetType.WARMUP }.sortedBy { it.setIndex }
    if (logged.isEmpty()) return "No sets logged"
    val tokens = logged.map { token(e, it.weightKg, it.reps, it.durationSeconds, it.distanceKm, unit) }
    if (tokens.distinct().size == 1) return if (tokens.size == 1) tokens[0] else "${tokens.size} × ${tokens[0]}"
    val weight = logged.map { it.weightKg }.distinct().singleOrNull()
    if (e.kind == LoggingKind.STRENGTH && weight != null && logged.all { it.reps != null }) {
        return "${formatWeight(weight, unit, signed = e.bodyweight)} × ${logged.joinToString(" · ") { "${it.reps}" }}"
    }
    return tokens.joinToString(" · ")
}
