package com.reprise.core.session

import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.parseMillis
import com.reprise.core.stats.formatValue
import com.reprise.core.units.LB_PER_KG
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.ulp

/*
 * Personal records at log time, judged on the device. Port of
 * `web/src/features/session/{records,recordFormat}.ts`; `api` judges the same cases
 * (`contract/personal-records.json`).
 */

@Serializable
enum class RecordType { MAX_WEIGHT, MAX_VOLUME, MAX_REPS, EST_1RM, MAX_DURATION, MAX_DISTANCE }

/** The order a session's records are named in: the most telling first. */
val RECORD_ORDER =
    listOf(
        RecordType.EST_1RM,
        RecordType.MAX_WEIGHT,
        RecordType.MAX_VOLUME,
        RecordType.MAX_DURATION,
        RecordType.MAX_DISTANCE,
        RecordType.MAX_REPS,
    )

@Serializable
data class RecordHit(
    val type: RecordType,
    val value: Double,
)

@Serializable
data class RecordBest(
    val type: RecordType,
    val value: Double,
    val previous: Double,
)

@Serializable
data class PoolSet(
    val set: ExerciseSet,
    val exerciseId: String,
    val fromEarlierSession: Boolean,
)

/** Epley, as the server computes it: a ten-decimal factor, then one HALF_UP rounding to the hundredth. Up to 12 reps. */
fun estimatedOneRepMax(
    weightKg: Double,
    reps: Int,
): Double? {
    if (reps < 1 || reps > 12) return null
    val factor = 1 + jsRound(reps / 30.0 * 1e10) / 1e10
    val value = if (reps == 1) weightKg else weightKg * factor
    return sign(value) * jsRound(abs(value) * 100 * (1 + 1.0.ulp)) / 100
}

private fun values(set: ExerciseSet): List<RecordHit> {
    if (!set.completed || set.setType == SetType.WARMUP) return emptyList()
    val estimate = if (set.weightKg != null && set.reps != null) estimatedOneRepMax(set.weightKg, set.reps) else null
    return listOfNotNull(
        set.weightKg?.let { RecordHit(RecordType.MAX_WEIGHT, it) },
        set.reps?.let { RecordHit(RecordType.MAX_REPS, it.toDouble()) },
        estimate?.let { RecordHit(RecordType.EST_1RM, it) },
        set.durationSeconds?.let { RecordHit(RecordType.MAX_DURATION, it.toDouble()) },
        set.distanceKm?.let { RecordHit(RecordType.MAX_DISTANCE, it) },
    )
}

/**
 * The records [set] breaks: each value beating every earlier one of its type, where at least one of
 * them came from an earlier session (the first session sets no records).
 */
fun recordsForSet(
    set: ExerciseSet,
    exerciseId: String,
    earlier: List<PoolSet>,
): List<RecordBest> {
    val pool =
        earlier.filter { it.exerciseId == exerciseId }.flatMap { p ->
            values(p.set).map {
                it to
                    p.fromEarlierSession
            }
        }
    return values(set).mapNotNull { hit ->
        val same = pool.filter { it.first.type == hit.type }
        if (same.none { it.second } || !same.all { hit.value > it.first.value }) return@mapNotNull null
        RecordBest(hit.type, hit.value, same.maxOf { it.first.value })
    }
}

/** The exercise's sets in a session, in exercise and set order, across every entry of it. */
fun exerciseSets(
    session: Session,
    exerciseId: String,
): List<ExerciseSet> =
    session.exercises.sortedBy { it.orderIndex }.filter { it.exerciseId == exerciseId }.flatMap { e ->
        e.sets.sortedBy { it.setIndex }
    }

/** When the session began, in epoch milliseconds; NaN when it cannot be read. */
fun sessionStart(session: Session): Double = parseMillis(session.startedAt ?: session.performedOn)

/** [setIndex] counts across every entry of the exercise in [current], in exercise and set order. */
fun poolFor(
    sessions: List<Session>,
    current: Session,
    exerciseId: String,
    setIndex: Int,
): List<PoolSet> {
    val start = sessionStart(current)
    val history =
        sessions.filter { it.status == SessionStatus.COMPLETED && sessionStart(it) < start }.flatMap { s ->
            exerciseSets(s, exerciseId).map { PoolSet(it, exerciseId, fromEarlierSession = true) }
        }
    val today =
        exerciseSets(
            current,
            exerciseId,
        ).take(setIndex).map { PoolSet(it, exerciseId, fromEarlierSession = false) }
    return (history + today).filter { it.set.completed && it.set.setType != SetType.WARMUP }
}

/** A record's figure: an estimate as a whole kg or lb, the rest by their own unit. */
fun formatRecordValue(
    hit: RecordHit,
    unit: WeightUnit,
): String =
    when (hit.type) {
        RecordType.EST_1RM -> "${jsString(
            jsRound(hit.value * if (unit == WeightUnit.LB) LB_PER_KG else 1.0),
        )} ${unit.label}"

        RecordType.MAX_DURATION -> formatValue(hit.value, "s", unit)

        RecordType.MAX_DISTANCE -> formatValue(hit.value, "km", unit)

        RecordType.MAX_REPS -> formatValue(hit.value, "reps", unit)

        else -> formatValue(hit.value, "kg", unit)
    }
