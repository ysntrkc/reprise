package com.reprise.core.recovery

import com.reprise.core.CalendarDate
import com.reprise.core.MirrorRow
import com.reprise.core.balance.completedSessionDate
import com.reprise.core.balance.hardSetEntries
import com.reprise.core.dayNumber
import com.reprise.core.jsRound
import com.reprise.core.lenient
import com.reprise.core.number
import com.reprise.core.session.estimatedOneRepMax
import com.reprise.core.toIsoDate
import kotlinx.serialization.json.JsonObject
import kotlin.math.floor

/** The window, ending on the last session, whose best estimate stands for current strength. */
private const val RECENT_BEST_DAYS = 28

/** No study measures loss this far out, so the card shows no number beyond it. */
private const val LONG_BREAK_DAYS = 182

private data class Band(
    val fromDay: Int,
    val lowPercent: Int,
    val highPercent: Int,
)

/** Strength holds for about three weeks (research §A); nothing is claimed before the first band. */
private val BANDS = listOf(Band(21, 90, 100), Band(42, 85, 95), Band(84, 80, 92))

sealed interface StrengthAfterBreak {
    data object None : StrengthAfterBreak

    data class LongBreak(
        val daysOff: Int,
        val lastTrained: String,
    ) : StrengthAfterBreak

    data class Range(
        val daysOff: Int,
        val lastTrained: String,
        val recentBestKg: Double,
        val recentBestOn: String,
        val lowPercent: Int,
        val highPercent: Int,
        val lowKg: Double,
        val highKg: Double,
    ) : StrengthAfterBreak
}

private data class TrainedDay(
    val day: Long,
    val date: CalendarDate,
    val best: Double?,
)

/** Positive load only: an assisted or unloaded set has no meaningful one-rep maximum. */
private fun JsonObject.estimate(): Double? {
    val weight = lenient { number("weightKg") }?.takeIf { it.isFinite() } ?: return null
    val reps = lenient { number("reps") }?.takeIf { it.isFinite() } ?: return null
    if (weight <= 0 || reps != floor(reps)) return null
    return estimatedOneRepMax(weight, reps.toInt())
}

private fun trainedDays(
    sessions: List<MirrorRow>,
    exerciseId: String,
): List<TrainedDay> =
    sessions.mapNotNull { row ->
        val date = row.completedSessionDate() ?: return@mapNotNull null
        val sets =
            row
                .hardSetEntries()
                ?.filter { it.exerciseId == exerciseId }
                ?.flatMap { it.sets }
                .orEmpty()
        if (sets.isEmpty()) return@mapNotNull null
        TrainedDay(dayNumber(date), date, sets.mapNotNull { it.estimate() }.maxOrNull())
    }

/** The best estimate in the 28 days up to the last session; a tie keeps the later day. */
private fun recentBest(
    days: List<TrainedDay>,
    lastDay: Long,
): TrainedDay? =
    days
        .filter { it.best != null && it.day <= lastDay && it.day > lastDay - RECENT_BEST_DAYS }
        .maxWithOrNull(compareBy<TrainedDay> { it.best }.thenBy { it.day })

private fun twoDecimals(value: Double): Double = jsRound(value * 100) / 100

/**
 * How much of an exercise's recent strength is likely left after time off (F-23). Pure: the
 * sessions come from the mirror and [today] from the device clock. Display only, never a load.
 */
fun strengthAfterBreak(
    sessions: List<MirrorRow>,
    exerciseId: String,
    today: CalendarDate,
): StrengthAfterBreak {
    val days = trainedDays(sessions, exerciseId)
    val last = days.maxByOrNull { it.day } ?: return StrengthAfterBreak.None
    val daysOff = (dayNumber(today) - last.day).toInt()
    val best = recentBest(days, last.day) ?: return StrengthAfterBreak.None
    val bestKg = best.best ?: return StrengthAfterBreak.None
    if (daysOff < BANDS.first().fromDay) return StrengthAfterBreak.None
    val lastTrained = toIsoDate(last.date)
    if (daysOff >= LONG_BREAK_DAYS) return StrengthAfterBreak.LongBreak(daysOff, lastTrained)
    val band = BANDS.last { daysOff >= it.fromDay }
    return StrengthAfterBreak.Range(
        daysOff = daysOff,
        lastTrained = lastTrained,
        recentBestKg = bestKg,
        recentBestOn = toIsoDate(best.date),
        lowPercent = band.lowPercent,
        highPercent = band.highPercent,
        lowKg = twoDecimals(bestKg * band.lowPercent / 100),
        highKg = twoDecimals(bestKg * band.highPercent / 100),
    )
}
