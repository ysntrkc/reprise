package com.reprise.app.session.screen

import com.reprise.core.MirrorRow
import com.reprise.core.progression.Prescription
import com.reprise.core.progression.PrescriptionContext
import com.reprise.core.progression.Rule
import com.reprise.core.progression.formatReason
import com.reprise.core.progression.prescribe
import com.reprise.core.progression.sessionsBefore
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.StartMirrors
import com.reprise.core.session.eligibleSetsFor
import com.reprise.core.session.frozenTargetWeightKg
import com.reprise.core.stats.formatClock
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** What the reason line can say about an exercise's frozen prescription. */
sealed interface ReasonResult {
    data object Unavailable : ReasonResult

    data class Match(
        val prescription: Prescription,
    ) : ReasonResult

    data class Drift(
        val prescription: Prescription,
        val storedWeightKg: Double?,
        val storedReps: Int?,
        val storedDurationSeconds: Int?,
    ) : ReasonResult
}

/**
 * Today's prescription for [exercise] against the one frozen when [session] was composed. Port of
 * `web/src/features/progression/usePrescriptionReason.ts`; its comments carry the reasoning for each
 * silence.
 */
fun reasonFor(
    sessionId: String,
    session: Session,
    exercise: SessionExercise,
    routine: MirrorRow?,
    mirrors: StartMirrors,
): ReasonResult {
    val exerciseId = exercise.exerciseId
    if (session.routineId == null || exerciseId == null || exercise.customName != null || routine == null) {
        return ReasonResult.Unavailable
    }
    val entries = (routine.data["exercises"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val entry = entries.firstOrNull { it.text("exerciseId") == exerciseId } ?: return ReasonResult.Unavailable
    val before = sessionsBefore(mirrors.sessions, session.performedOn, sessionId)
    val prescription =
        prescribe(
            entry,
            PrescriptionContext(
                routine.id,
                entries,
                session.placeId,
                before,
                mirrors.places,
                mirrors.exercises,
                mirrors.unit,
            ),
        )
    if (prescription.rule == Rule.NONE || prescription.rule == Rule.PYRAMID) return ReasonResult.Match(prescription)
    if (exercise.targetWeightKg == null && prescription.weightKg != null) return ReasonResult.Unavailable
    if (prescription.rule == Rule.DOUBLE && exercise.targetReps == null) return ReasonResult.Unavailable
    val routineDuration = (entry["targetDurationSeconds"] as? JsonPrimitive)?.intOrNull
    if (prescription.rule == Rule.TIME &&
        exercise.targetDurationSeconds == routineDuration &&
        exercise.targetDurationSeconds != prescription.durationSeconds
    ) {
        return ReasonResult.Unavailable
    }
    val hasHistory = eligibleSetsFor(before, exerciseId).isNotEmpty()
    val match =
        if (prescription.rule == Rule.TIME) {
            prescription.durationSeconds == exercise.targetDurationSeconds
        } else {
            frozenTargetWeightKg(prescription, entry, hasHistory) == exercise.targetWeightKg &&
                prescription.reps == exercise.targetReps
        }
    return if (match) {
        ReasonResult.Match(prescription)
    } else {
        ReasonResult.Drift(prescription, exercise.targetWeightKg, exercise.targetReps, exercise.targetDurationSeconds)
    }
}

/** The line `PrescriptionReason.tsx` shows; null where it shows nothing. */
fun reasonText(
    result: ReasonResult,
    unit: WeightUnit,
): String? =
    when (result) {
        ReasonResult.Unavailable -> {
            null
        }

        is ReasonResult.Match -> {
            formatReason(result.prescription.reason, unit)
        }

        is ReasonResult.Drift -> {
            val (stored, next) = driftParts(result, unit)
            "Prescribed ${stored.joinToString(", ")} when this session was opened. History, the routine, the " +
                "place's equipment or your display unit has changed since; today it would be ${next.joinToString(
                    ", ",
                )}."
        }
    }

private fun driftParts(
    drift: ReasonResult.Drift,
    unit: WeightUnit,
): Pair<List<String>, List<String>> {
    val p = drift.prescription
    val stored = mutableListOf<String>()
    val next = mutableListOf<String>()
    // Only the targets the rule prescribes can drift; a timed entry keeps the routine's reps.
    if (p.rule == Rule.TIME) {
        if (drift.storedDurationSeconds != p.durationSeconds) {
            stored += drift.storedDurationSeconds?.let { formatClock(it.toDouble()) } ?: "no duration"
            next += p.durationSeconds?.let { formatClock(it.toDouble()) } ?: "no duration"
        }
        return stored to next
    }
    if (drift.storedWeightKg != p.weightKg) {
        stored += drift.storedWeightKg?.let { formatWeight(it, unit) } ?: "no load"
        next += p.weightKg?.let { formatWeight(it, unit) } ?: "no load"
    }
    if (drift.storedReps != p.reps) {
        stored += drift.storedReps?.let { "$it reps" } ?: "no reps"
        next += p.reps?.let { "$it reps" } ?: "no reps"
    }
    return stored to next
}
