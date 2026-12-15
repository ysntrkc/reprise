package com.reprise.core.session

import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.stats.formatSignedValue
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.Serializable
import kotlin.math.abs

/*
 * The end-of-session summary: records broken, totals, and each exercise against the last session of
 * the same routine. Port of `web/src/features/session/summary.ts`.
 */

@Serializable
data class RecordSummary(
    val type: RecordType,
    val value: Double,
    val previous: Double,
    val exerciseId: String,
    /** The exercise's other record types this session, in [RECORD_ORDER]. */
    val also: List<RecordType>,
)

@Serializable
data class Versus(
    val exerciseId: String,
    val best: ExerciseSet,
    val change: String,
)

@Serializable
data class SessionSummary(
    val previousPerformedOn: String?,
    val durationSeconds: Int?,
    val workingSets: Int,
    val volumeKg: Double,
    val records: List<RecordSummary>,
    /** Null when the session follows no routine. */
    val versusLast: List<Versus>?,
)

private fun working(sets: List<ExerciseSet>) = sets.filter { it.completed && it.setType != SetType.WARMUP }

/** The last completed session of the same routine that began before [session]. */
fun previousSessionFor(
    session: Session,
    history: List<Session>,
): Session? {
    if (session.routineId == null) return null
    val start = sessionStart(session)
    return history
        .filter {
            it.status == SessionStatus.COMPLETED && it.routineId == session.routineId && sessionStart(
                it,
            ) < start
        }.maxByOrNull { sessionStart(it) }
}

/** Heaviest, then most reps, then longest; the first of equals. */
fun bestWorkingSet(
    session: Session,
    exerciseId: String,
): ExerciseSet? =
    working(exerciseSets(session, exerciseId))
        .sortedWith(
            compareByDescending<ExerciseSet> { it.weightKg ?: Double.NEGATIVE_INFINITY }
                .thenByDescending { it.reps ?: Int.MIN_VALUE }
                .thenByDescending { it.durationSeconds ?: Int.MIN_VALUE },
        ).firstOrNull()

private fun volume(sets: List<ExerciseSet>): Double? {
    val eligible = working(sets).filter { it.weightKg != null && it.reps != null }
    if (eligible.isEmpty()) return null
    val total = eligible.sumOf { s -> s.weightKg!!.coerceAtLeast(0.0) * s.reps!! * if (s.perSide) 2 else 1 }
    return jsRound(total * 100) / 100
}

private fun change(
    current: ExerciseSet,
    previous: ExerciseSet?,
    unit: WeightUnit,
): String {
    if (previous == null) return "New today"
    val fields =
        listOf<Triple<Double?, Double?, String>>(
            Triple(current.weightKg ?: 0.0, previous.weightKg ?: 0.0, "kg"),
            Triple(current.reps?.toDouble(), previous.reps?.toDouble(), "reps"),
            Triple(current.durationSeconds?.toDouble(), previous.durationSeconds?.toDouble(), "s"),
        )
    for ((value, old, suffix) in fields) {
        if (value == null || old == null || value == old) continue
        val delta = jsRound((value - old) * 100) / 100
        if (suffix == "s") return "${if (delta > 0) "+" else "−"}${jsString(abs(delta))} s"
        return formatSignedValue(delta, suffix, unit)
    }
    return "Same"
}

private fun recordFor(
    session: Session,
    earlier: List<Session>,
    exerciseId: String,
): RecordSummary? {
    val sets = exerciseSets(session, exerciseId)
    val pool = poolFor(earlier, session, exerciseId, 0)
    val hits = sets.flatMap { recordsForSet(it, exerciseId, pool) }.toMutableList()
    val total = volume(sets)
    val previousVolumes = earlier.mapNotNull { volume(exerciseSets(it, exerciseId)) }
    if (total != null && previousVolumes.isNotEmpty() && previousVolumes.all { total > it }) {
        hits += RecordBest(RecordType.MAX_VOLUME, total, previousVolumes.max())
    }
    val type = RECORD_ORDER.firstOrNull { type -> hits.any { it.type == type } } ?: return null
    val best = hits.filter { it.type == type }.maxBy { it.value }
    val also = RECORD_ORDER.filter { other -> other != type && hits.any { it.type == other } }
    return RecordSummary(best.type, best.value, best.previous, exerciseId, also)
}

/** [history] may hold any sessions; only completed ones that began before [session] count. */
fun summarise(
    session: Session,
    history: List<Session>,
    unit: WeightUnit = WeightUnit.KG,
): SessionSummary {
    val start = sessionStart(session)
    val earlier = history.filter { it.status == SessionStatus.COMPLETED && sessionStart(it) < start }
    val exerciseIds = session.exercises.mapNotNull { it.exerciseId }.distinct()
    val previous = previousSessionFor(session, earlier)
    val totals = sessionTotals(session)
    val versusLast =
        session.routineId?.let {
            exerciseIds.mapNotNull { exerciseId ->
                bestWorkingSet(session, exerciseId)?.let { best ->
                    Versus(exerciseId, best, change(best, previous?.let { p -> bestWorkingSet(p, exerciseId) }, unit))
                }
            }
        }
    return SessionSummary(
        previous?.performedOn,
        sessionDurationSeconds(session),
        totals.sets,
        totals.tonnageKg,
        exerciseIds.mapNotNull { recordFor(session, earlier, it) },
        versusLast,
    )
}
