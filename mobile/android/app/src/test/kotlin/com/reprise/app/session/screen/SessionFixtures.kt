package com.reprise.app.session.screen

import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType

/** Builders for the session screen's tests; every id a UUID, so drafts pass validation. */
fun uuid(n: Int) = "00000000-0000-7000-8000-" + n.toString().padStart(12, '0')

fun set(
    n: Int,
    index: Int = 0,
    weightKg: Double? = null,
    reps: Int? = null,
    completed: Boolean = false,
    durationSeconds: Int? = null,
    distanceKm: Double? = null,
    rpm: Int? = null,
    rir: Double? = null,
    rpe: Double? = null,
    restSeconds: Int? = null,
    setType: SetType = SetType.WORKING,
) = ExerciseSet(
    id = uuid(n),
    setIndex = index,
    setType = setType,
    reps = reps,
    weightKg = weightKg,
    perSide = false,
    durationSeconds = durationSeconds,
    distanceKm = distanceKm,
    rpm = rpm,
    rir = rir,
    rpe = rpe,
    restSeconds = restSeconds,
    completed = completed,
)

fun exercise(
    n: Int,
    order: Int,
    sets: List<ExerciseSet>,
    exerciseId: String? = null,
    customName: String? = "Exercise $n",
    kind: LoggingKind = LoggingKind.STRENGTH,
    bodyweight: Boolean = false,
    supersetGroup: String? = null,
    targetSets: Int? = null,
    targetReps: Int? = null,
    targetDurationSeconds: Int? = null,
    targetRestSeconds: Int? = null,
    note: String? = null,
) = SessionExercise(
    id = uuid(n),
    exerciseId = exerciseId,
    customName = if (exerciseId == null) customName else null,
    orderIndex = order,
    kind = kind,
    bodyweight = bodyweight,
    supersetGroup = supersetGroup,
    targetSets = targetSets,
    targetReps = targetReps,
    targetDurationSeconds = targetDurationSeconds,
    targetRestSeconds = targetRestSeconds,
    note = note,
    sets = sets,
)

fun session(
    vararg exercises: SessionExercise,
    startedAt: String? = "2026-11-14T15:00:00Z",
    status: SessionStatus = SessionStatus.DRAFT,
    placeId: String? = null,
    routineId: String? = null,
) = Session(
    performedOn = "2026-11-14",
    placeId = placeId,
    status = status,
    startedAt = startedAt,
    routineId = routineId,
    exercises = exercises.toList(),
)
