package com.reprise.core.session

/** numeric(6,2) on weights; generated loads (chips, progression, the plate loader) reuse it. */
const val SESSION_WEIGHT_LIMIT_KG = 9999.99

/** The server's limit on a set's note. */
const val SET_NOTE_MAX = 255

sealed interface Validation {
    data object Valid : Validation

    /** The first refusal, at the field's dotted path ("exercises.0.sets.0.rpe"; "" for the session). */
    data class Invalid(
        val path: String,
        val message: String,
    ) : Validation
}

/**
 * The boundary every write crosses, before anything reaches the outbox: a draft the push refuses
 * `MALFORMED` dead-letters and is never sent. Port of `web/src/features/session/validate.ts`; fields
 * are checked in that schema's order, so the first refusal names the same field the web's does.
 */
fun validateSession(session: Session): Validation = sessionIssues(session).firstOrNull() ?: Validation.Valid

private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

private class Issues {
    val list = mutableListOf<Validation.Invalid>()

    fun check(
        ok: Boolean,
        path: String,
        message: String,
    ) {
        if (!ok) list += Validation.Invalid(path, message)
    }
}

private fun sessionIssues(session: Session): List<Validation.Invalid> =
    Issues()
        .apply {
            check(ISO_DATE.matches(session.performedOn), "performedOn", "performedOn must be a date")
            uuid(session.placeId, "placeId")
            atLeast(session.durationSeconds, 0, "durationSeconds")
            session.perceivedEffort?.let { check(it in 1..10, "perceivedEffort", "perceived effort must be 1 to 10") }
            uuid(session.routineId, "routineId")
            check(session.exercises.size <= 200, "exercises", "at most 200 exercises in one session")
            session.exercises.forEachIndexed { i, exercise -> exercise(exercise, "exercises.$i") }
            check(
                session.status != SessionStatus.COMPLETED || session.completedAt != null,
                "",
                "BR-02: a completed session carries a completion timestamp",
            )
        }.list

private fun Issues.exercise(
    exercise: SessionExercise,
    at: String,
) {
    uuid(exercise.id, "$at.id")
    uuid(exercise.exerciseId, "$at.exerciseId")
    exercise.customName?.let { check(it.length <= 160, "$at.customName", "a name takes at most 160 characters") }
    atLeast(exercise.orderIndex, 0, "$at.orderIndex")
    uuid(exercise.supersetGroup, "$at.supersetGroup")
    atLeast(exercise.targetSets, 0, "$at.targetSets")
    atLeast(exercise.targetReps, 0, "$at.targetReps")
    exercise.targetSetReps?.let { targets(it, "$at.targetSetReps") }
    weight(exercise.targetWeightKg, "$at.targetWeightKg", "target weight")
    atLeast(exercise.targetDurationSeconds, 0, "$at.targetDurationSeconds")
    atLeast(exercise.targetRestSeconds, 0, "$at.targetRestSeconds")
    check(exercise.sets.size <= 100, "$at.sets", "at most 100 sets on one exercise")
    exercise.sets.forEachIndexed { i, set -> set(set, "$at.sets.$i") }
    check(
        exercise.targetSetReps == null || exercise.kind == LoggingKind.STRENGTH,
        at,
        "per-set rep targets are STRENGTH only",
    )
    check(
        exercise.exerciseId != null || exercise.customName != null,
        at,
        "BR-01: an entry names a catalogue exercise, a free-text name, or both",
    )
}

private fun Issues.targets(
    targets: List<String>,
    at: String,
) {
    // Length before elements, as the web's array schema checks it.
    check(targets.isNotEmpty(), at, "targetSetReps needs at least one element")
    check(targets.size <= 100, at, "at most 100 per-set targets")
    targets.forEachIndexed { i, target ->
        check(target.length <= 20, "$at.$i", "a per-set rep target takes at most 20 characters")
        check(target.isNotBlank(), "$at.$i", "a per-set rep target must not be blank")
    }
}

private fun Issues.set(
    set: ExerciseSet,
    at: String,
) {
    uuid(set.id, "$at.id")
    atLeast(set.setIndex, 0, "$at.setIndex")
    atLeast(set.reps, 0, "$at.reps")
    set.repsLabel?.let { check(it.length <= 20, "$at.repsLabel", "a rep label takes at most 20 characters") }
    weight(set.weightKg, "$at.weightKg", "weight")
    atLeast(set.durationSeconds, 0, "$at.durationSeconds")
    set.distanceKm?.let {
        check(it >= 0, "$at.distanceKm", "distance must be zero or more")
        check(it <= 999.999, "$at.distanceKm", "distance must be at most 999.999 km")
        check(hasDecimalPlaces(it, 3), "$at.distanceKm", "distance takes at most three decimal places")
    }
    atLeast(set.rpm, 0, "$at.rpm")
    set.rir?.let {
        check(it in 0.0..10.0, "$at.rir", "rir must be 0 to 10")
        check(hasDecimalPlaces(it, 1), "$at.rir", "rir takes one decimal place")
    }
    set.rpe?.let {
        check(it in 6.0..10.0, "$at.rpe", "rpe must be 6 to 10")
        check(hasDecimalPlaces(it, 1), "$at.rpe", "rpe takes one decimal place")
    }
    atLeast(set.restSeconds, 0, "$at.restSeconds")
    set.note?.let { check(it.length <= SET_NOTE_MAX, "$at.note", "a set note takes at most 255 characters") }
    check(
        set.rir == null || set.rpe == null,
        at,
        "a set carries rir or rpe, never both — the scale it was logged in is the one it keeps",
    )
}

private fun Issues.uuid(
    value: String?,
    at: String,
) = value?.let { check(UUID.matches(it), at, "$at must be a UUID") }

private fun Issues.atLeast(
    value: Int?,
    floor: Int,
    at: String,
) = value?.let { check(it >= floor, at, "$at must be at least $floor") }

private fun Issues.weight(
    value: Double?,
    at: String,
    name: String,
) = value?.let {
    check(it >= -SESSION_WEIGHT_LIMIT_KG, at, "$name must be at least -9999.99 kg")
    check(it <= SESSION_WEIGHT_LIMIT_KG, at, "$name must be at most 9999.99 kg")
    check(hasDecimalPlaces(it, 2), at, "$name takes at most two decimal places")
}

/**
 * True when the number has at most [places] decimals, read off its shortest decimal form rather than
 * by multiplying (7.55 × 10 is 75.49999999999999). The exponent counts: 1.0E-7 has seven places.
 * Trailing zeros are dropped because Kotlin prints 60.0 where JavaScript prints 60.
 */
fun hasDecimalPlaces(
    value: Double,
    places: Int,
): Boolean {
    if (!value.isFinite()) return false
    val text = value.toString().lowercase()
    val mantissa = text.substringBefore('e')
    val exponent = text.substringAfter('e', "0").toInt()
    val fraction = mantissa.substringAfter('.', "").trimEnd('0').length
    return maxOf(0, fraction - exponent) <= places
}
