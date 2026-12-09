import { useLiveQuery } from 'dexie-react-hooks'
import { db, type MirroredRow } from '../../db/schema'
import { useWeightUnit } from '../units/UnitProvider'
import { frozenTargetWeightKg } from '../session/compose'
import { eligibleSetsFor } from '../session/lastValues'
import type { SessionExerciseDraft } from '../session/types'
import { prescribe } from './prescribe'
import { sessionsBefore } from './history'
import type { RoutineEntry } from './rules'
import type { Prescription } from './types'

export type PrescriptionReasonResult =
  | { status: 'MATCH'; prescription: Prescription }
  | {
      status: 'DRIFT'
      prescription: Prescription
      storedWeightKg: number | null
      storedReps: number | null
      storedDurationSeconds: number | null
    }
  | { status: 'UNAVAILABLE' }
  | { status: 'LOADING' }

export function usePrescriptionReason(session: MirroredRow, exercise: SessionExerciseDraft): PrescriptionReasonResult {
  const unit = useWeightUnit()
  const routineId = typeof session.data.routineId === 'string' ? session.data.routineId : null
  const routine = useLiveQuery(
    () => (routineId == null ? null : db.routines.get(routineId).then((r) => r ?? null)),
    [routineId],
  )
  const places = useLiveQuery(() => db.places.toArray(), [])
  const exercises = useLiveQuery(() => db.exercises.toArray(), [])
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])

  if (
    (routineId != null && routine === undefined) ||
    places === undefined ||
    exercises === undefined ||
    sessions === undefined
  ) {
    return { status: 'LOADING' }
  }

  if (
    routineId == null ||
    exercise.exerciseId == null ||
    exercise.customName != null ||
    routine == null
  ) {
    return { status: 'UNAVAILABLE' }
  }

  const entries = Array.isArray(routine.data.exercises) ? routine.data.exercises : []
  const entry = entries.find(
    (item) =>
      typeof item === 'object' &&
      item !== null &&
      (item as Record<string, unknown>).exerciseId === exercise.exerciseId,
  )
  if (typeof entry !== 'object' || entry === null) return { status: 'UNAVAILABLE' }

  const performedOn = typeof session.data.performedOn === 'string' ? session.data.performedOn : ''
  const before = sessionsBefore(sessions, performedOn, session.id)

  const prescription = prescribe(entry as Record<string, unknown>, {
    routineId,
    routineEntries: entries as Record<string, unknown>[],
    placeId: typeof session.data.placeId === 'string' ? session.data.placeId : null,
    sessions: before,
    places,
    exercises,
    unit,
  })

  if (prescription.rule === 'NONE') return { status: 'MATCH', prescription }
  // Pyramid loads are derived per set and are not frozen on the session entry, so there is no
  // scalar target to compare without fabricating a warning.
  if (prescription.rule === 'PYRAMID') return { status: 'MATCH', prescription }

  // Every session composed before F-21 stored no target weight, and from the data
  // alone that cannot be told apart from drift; silence beats a false "history has changed" warning.
  if (exercise.targetWeightKg == null && prescription.weightKg != null) return { status: 'UNAVAILABLE' }

  // Sessions composed before F-21 stored no reps for a rep range (label only), and every
  // F-21 DOUBLE composition writes concrete reps, so a null here is legacy, not drift.
  if (prescription.rule === 'DOUBLE' && exercise.targetReps == null) return { status: 'UNAVAILABLE' }

  // A TIME session composed before F-21 stored the routine's duration, and so does a post-F-21
  // first-time composition; the data cannot tell them apart, so when the stored duration equals
  // the routine's and the recomputed one differs we stay silent.
  // The accepted cost is that a genuine drift in that one shape (older history synced in after a
  // first-time composition) is not flagged; the frozen values are still what the card shows.
  const routineTargetDurationSeconds = (entry as Record<string, unknown>).targetDurationSeconds
  if (
    prescription.rule === 'TIME' &&
    exercise.targetDurationSeconds === routineTargetDurationSeconds &&
    exercise.targetDurationSeconds !== prescription.durationSeconds
  ) {
    return { status: 'UNAVAILABLE' }
  }

  const hasHistory = eligibleSetsFor(before, exercise.exerciseId).length > 0
  const isMatch =
    prescription.rule === 'TIME'
      ? prescription.durationSeconds === exercise.targetDurationSeconds
      : frozenTargetWeightKg(prescription, entry as RoutineEntry, hasHistory) === exercise.targetWeightKg &&
        prescription.reps === exercise.targetReps

  return isMatch
    ? { status: 'MATCH', prescription }
    : {
        status: 'DRIFT',
        prescription,
        storedWeightKg: exercise.targetWeightKg,
        storedReps: exercise.targetReps,
        storedDurationSeconds: exercise.targetDurationSeconds,
      }
}
