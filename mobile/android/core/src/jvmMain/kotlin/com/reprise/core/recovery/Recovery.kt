package com.reprise.core.recovery

import com.reprise.core.CalendarDate
import com.reprise.core.MirrorRow
import com.reprise.core.balance.CANONICAL_MUSCLES
import com.reprise.core.balance.HardSetEntry
import com.reprise.core.balance.completedSessionDate
import com.reprise.core.balance.hardSetEntries
import com.reprise.core.balance.muscleWeights
import com.reprise.core.boolean
import com.reprise.core.lenient
import com.reprise.core.number
import com.reprise.core.parseIsoDate
import com.reprise.core.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.pow

private const val MS_PER_HOUR = 3_600_000.0
private const val WEEK_HOURS = 7 * 24
private const val RECENT_HOURS = 28 * 24
private val SLOW_RECOVERY = setOf("chest", "lats", "middle back", "lower back", "quadriceps", "hamstrings", "glutes")
private val WIRE_TIME =
    Regex(
        """T(?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d(?:\.\d{1,9})?(?:Z|[+-](?:(?:0\d|1[0-7]):[0-5]\d|18:00))""",
        RegexOption.IGNORE_CASE,
    )

enum class MuscleState { RECOVERED, RECOVERING, FATIGUED }

internal fun recoveryState(fatigue: Double): MuscleState =
    when {
        fatigue < 0.25 -> MuscleState.RECOVERED
        fatigue < 0.6 -> MuscleState.RECOVERING
        else -> MuscleState.FATIGUED
    }

data class MuscleRecovery(
    val muscle: String,
    val fatigue: Double,
    val state: MuscleState,
    val hardSets7d: Double,
    val volumeKg7d: Double,
    val hoursSinceLastTrained: Double?,
    val notTrainedLately: Boolean,
)

data class Recovery(
    val muscles: List<MuscleRecovery>,
    val suggestions: List<String>,
    val hasRecentSession: Boolean,
)

private class Totals(
    var fatigue: Double = 0.0,
    var hardSets7d: Double = 0.0,
    var volumeKg7d: Double = 0.0,
    var hoursSinceLastTrained: Double = Double.POSITIVE_INFINITY,
)

/** Derive recovery from the mirror without reading the clock or the database. */
fun computeRecovery(
    sessions: List<MirrorRow>,
    exercisesById: Map<String, MirrorRow>,
    now: Instant,
    zone: ZoneId = ZoneId.systemDefault(),
): Recovery {
    var hasRecentSession = false
    val totals = CANONICAL_MUSCLES.associateWith { Totals() }
    for (row in sessions) {
        val date = row.completedSessionDate() ?: continue
        val completedAt = row.completionTime(date, now, zone) ?: continue
        val hours = (now.toEpochMilli() - completedAt.toEpochMilli()) / MS_PER_HOUR
        if (hours < 0) continue
        val entries = row.hardSetEntries() ?: continue
        if (hours <= RECENT_HOURS) hasRecentSession = true
        addSession(totals, entries, exercisesById, hours)
    }
    val muscles =
        totals.map { (muscle, total) ->
            val score = total.fatigue.coerceAtMost(1.0)
            MuscleRecovery(
                muscle = muscle,
                fatigue = score,
                state = recoveryState(score),
                hardSets7d = total.hardSets7d,
                volumeKg7d = total.volumeKg7d,
                hoursSinceLastTrained = total.hoursSinceLastTrained.takeIf { it.isFinite() },
                notTrainedLately = total.hoursSinceLastTrained > RECENT_HOURS,
            )
        }
    // Stable sort keeps the canonical order for ties in both keys.
    val suggestions =
        muscles
            .filter { it.state == MuscleState.RECOVERED }
            .sortedWith(compareByDescending(MuscleRecovery::notTrainedLately).thenBy(MuscleRecovery::hardSets7d))
            .take(3)
            .map(MuscleRecovery::muscle)
    return Recovery(muscles, suggestions, hasRecentSession)
}

private fun addSession(
    totals: Map<String, Totals>,
    entries: List<HardSetEntry>,
    exercisesById: Map<String, MirrorRow>,
    hours: Double,
) {
    val withinWeek = hours <= WEEK_HOURS
    val stimulus = mutableMapOf<String, Double>()
    for ((exerciseId, sets) in entries) {
        if (sets.isEmpty()) continue
        val shares = exercisesById[exerciseId]?.data?.muscleWeights() ?: continue
        val reserveEffort = if (withinWeek) sets.sumOf { it.effort() } else 0.0
        val volume = if (withinWeek) sets.sumOf { it.setVolume() } else 0.0
        for ((muscle, share) in shares) {
            val total = totals[muscle] ?: continue
            total.hoursSinceLastTrained = minOf(total.hoursSinceLastTrained, hours)
            if (!withinWeek) continue
            total.hardSets7d += share * sets.size
            total.volumeKg7d += share * volume
            stimulus[muscle] = (stimulus[muscle] ?: 0.0) + share * reserveEffort
        }
    }
    for ((muscle, sum) in stimulus) {
        val load = 1 - exp(-sum / 6)
        val halfLife = if (muscle in SLOW_RECOVERY) 48 else 36
        totals.getValue(muscle).fatigue += load * 2.0.pow(-hours / halfLife)
    }
}

private fun MirrorRow.completionTime(
    date: CalendarDate,
    now: Instant,
    zone: ZoneId,
): Instant? {
    val raw = data["completedAt"]
    if (raw != null && raw != JsonNull) {
        val stamp = data.text("completedAt") ?: return null
        if (parseIsoDate(stamp.take(10)) == null || !WIRE_TIME.matches(stamp.drop(10))) return null
        return runCatching { Instant.parse(stamp) }.getOrNull()
    }
    val day = LocalDate.of(date.year, date.month, date.day)
    val today = now.atZone(zone).toLocalDate()
    if (day > today) return null
    // Today's date-only record already says COMPLETED, so its estimated age is zero.
    if (day == today) return now
    return day
        .plusDays(1)
        .atStartOfDay(zone)
        .toInstant()
        .minusMillis(1)
}

private fun JsonObject.effort(): Double {
    val reserve = finiteNumber("rir") ?: finiteNumber("rpe")?.let { 10 - it } ?: return 0.8
    return when {
        reserve <= 1 -> 1.0
        reserve < 4 -> 0.8
        else -> 0.5
    }
}

private fun JsonObject.finiteNumber(key: String): Double? = lenient { number(key) }?.takeIf { it.isFinite() }

private fun JsonObject.setVolume(): Double {
    val load = (finiteNumber("weightKg") ?: 0.0).coerceAtLeast(0.0)
    val reps = finiteNumber("reps") ?: 0.0
    return load * reps * if (lenient { boolean("perSide") } == true) 2 else 1
}
