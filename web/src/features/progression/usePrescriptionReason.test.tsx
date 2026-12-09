import { render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { db, type MirroredRow } from '../../db/schema'
import type { SessionExerciseDraft } from '../session/types'
import { usePrescriptionReason } from './usePrescriptionReason'

const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000d1'
const EXERCISE_ID = '018f0000-0000-7000-8000-0000000000b1'
const ENTRY_ID = '018f0000-0000-7000-8000-0000000000e1'
const ID_A = '018f0000-0000-7000-8000-00000000000a'
const ID_B = '018f0000-0000-7000-8000-00000000000b'
const ID_Z = '018f0000-0000-7000-8000-00000000000f'

const toUuid = (id: string): string => {
  if (id === 'r') return ROUTINE_ID
  if (id === 'bench') return EXERCISE_ID
  if (id === 'entry') return ENTRY_ID
  if (id === 'a') return ID_A
  if (id === 'b') return ID_B
  if (id === 'z') return ID_Z
  return id
}

const row = (id: string, data: Record<string, unknown>): MirroredRow => ({
  id: toUuid(id),
  version: 1,
  updatedAt: '',
  deletedAt: null,
  clientUpdatedAt: null,
  data: {
    ...data,
    ...(typeof data.routineId === 'string' ? { routineId: toUuid(data.routineId) } : {}),
  },
})

const exercise = (targets: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft => ({
  id: ENTRY_ID,
  exerciseId: EXERCISE_ID,
  customName: null,
  orderIndex: 0,
  kind: 'STRENGTH',
  bodyweight: false,
  supersetGroup: null,
  targetSets: 3,
  targetReps: 5,
  targetWeightKg: 102.5,
  targetDurationSeconds: null,
  targetRestSeconds: null,
  note: null,
  sets: [],
  ...targets,
})

const routine = (targetReps = '5') =>
  row('r', {
    name: 'Push',
    placeId: null,
    exercises: [{ exerciseId: EXERCISE_ID, kind: 'STRENGTH', targetSets: 3, targetReps }],
  })

const prior = (id: string, date: string, weightKg = 100) =>
  row(id, {
    status: 'COMPLETED',
    routineId: 'r',
    performedOn: date,
    placeId: null,
    exercises: [
      {
        exerciseId: EXERCISE_ID,
        targetSets: 3,
        targetReps: 5,
        sets: [5, 5, 5].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg })),
      },
    ],
  })

const current = () =>
  row('b', {
    status: 'DRAFT',
    routineId: 'r',
    performedOn: '2026-09-24',
    placeId: null,
    exercises: [exercise()],
  })

function Probe({ session, target = exercise() }: { session: MirroredRow; target?: SessionExerciseDraft }) {
  const result = usePrescriptionReason(session, target)
  return (
    <output>
      {result.status}
      {result.status === 'DRIFT' ? `:${result.storedWeightKg}:${result.prescription.weightKg}` : ''}
    </output>
  )
}

afterEach(() => localStorage.clear())

beforeEach(async () => {
  await db.open()
  await db.routines.clear()
  await db.places.clear()
  await db.exercises.clear()
  await db.workoutSessions.clear()
})

describe('usePrescriptionReason', () => {
  it('should_returnLoadingOnFirstRender_whileQueriesAreInFlight', () => {
    // Given / When: initially rendered before Dexie live queries resolve
    render(<Probe session={current()} />)
    // Then
    expect(screen.getByText('LOADING')).toBeInTheDocument()
  })

  it('should_beUnavailableWhenRoutineWasDeleted_andKeepTheStoredTarget', async () => {
    // Given: the current draft still carries its 102.5 kg target; routine is gone
    render(<Probe session={current()} />)
    // When / Then: no reason is fabricated and the stored target is untouched
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
    expect(exercise().targetWeightKg).toBe(102.5)
  })

  it('should_detectDriftWhenRoutineRangeWasEdited_afterComposition', async () => {
    // Given: a current routine range produces a different rep recommendation than stored
    await db.routines.put(routine('8-12'))
    await db.workoutSessions.put(prior('a', '2026-09-23'))
    // When / Then
    render(<Probe session={current()} />)
    expect(await screen.findByText(/^DRIFT:102.5:/)).toBeInTheDocument()
  })

  it('should_includeEarlierSameDayIdButExcludeCurrentSession_when_recomputing', async () => {
    // Given: same date, a is prior; b is the current session at 102.5
    await db.routines.put(routine())
    await db.workoutSessions.bulkPut([prior('a', '2026-09-24'), prior('z', '2026-09-24', 200), current()])
    // When / Then: z is later than b, so it must not leak into the reason
    render(<Probe session={current()} />)
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })

  it('should_beUnavailableForAdHocOrCustomName_when_noRoutineEntryCanMatch', async () => {
    // Given / When / Then
    await db.routines.put(routine())
    render(<Probe session={row('b', { ...current().data, routineId: null })} />)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
  })

  it('should_beUnavailableWhenStoredTargetWeightIsNull_whileHistoryYieldsPrescription', async () => {
    // Given: a session whose stored targetWeightKg is null while history now yields 102.5
    await db.routines.put(routine())
    await db.workoutSessions.put(prior('a', '2026-09-23'))
    render(<Probe session={current()} target={exercise({ targetWeightKg: null })} />)
    // When / Then: wait for queries to resolve from LOADING to UNAVAILABLE
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
  })

  it('should_match_whenRoutineEntryHasAmrapOrNonePrescription', async () => {
    // Given: a routine entry with targetReps: 'AMRAP' -> MATCH (NONE prescription)
    await db.routines.put(routine('AMRAP'))
    render(<Probe session={current()} target={exercise({ targetReps: null })} />)
    // When / Then
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })

  it('should_neverReportDrift_when_aPyramidIsRecomputed', async () => {
    await db.routines.put(row('r', {
      name: 'Push', placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'STRENGTH', targetSets: 3, targetSetReps: ['12', '10', '8'] }],
    }))
    await db.workoutSessions.put(row('a', {
      status: 'COMPLETED', routineId: 'r', performedOn: '2026-09-23', placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'STRENGTH', targetSets: 3, targetSetReps: ['12', '10', '8'],
        sets: [[12, 60], [10, 65], [8, 70]].map(([reps, weightKg]) => ({ setType: 'WORKING', completed: true, reps, weightKg })) }],
    }))

    render(<Probe session={current()} target={exercise({ targetWeightKg: 999, targetReps: 5, targetSetReps: ['12', '10', '8'] })} />)
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })

  it('should_beUnavailableWhenTimeEntryStoredRoutineDuration_andMatchWhenStoredPrescription', async () => {
    // Given: HOLD routine entry 30 s, prior completed session hit 30 s (recomputes to 35 s)
    const holdRoutine = row('r', {
      name: 'Core',
      placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'HOLD', targetSets: 3, targetDurationSeconds: 30 }],
    })
    const priorHoldSession = row('a', {
      status: 'COMPLETED',
      routineId: 'r',
      performedOn: '2026-09-23',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          kind: 'HOLD',
          targetSets: 3,
          targetDurationSeconds: 30,
          sets: [30, 30, 30].map((durationSeconds) => ({
            setType: 'WORKING',
            completed: true,
            durationSeconds,
          })),
        },
      ],
    })
    await db.routines.put(holdRoutine)
    await db.workoutSessions.put(priorHoldSession)

    // Current session stored 30 s (pre-F-21 routine duration) -> UNAVAILABLE (not DRIFT)
    const targetPreF21 = exercise({
      kind: 'HOLD',
      targetSets: 3,
      targetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: 30,
    })
    const { unmount } = render(<Probe session={current()} target={targetPreF21} />)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
    unmount()

    // Current session stored 35 s with recompute 35 s -> MATCH
    const targetPostF21 = exercise({
      kind: 'HOLD',
      targetSets: 3,
      targetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: 35,
    })
    render(<Probe session={current()} target={targetPostF21} />)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('MATCH')).toBeInTheDocument()
  })

  it('should_returnUnavailable_when_firstTimeTimeSessionLaterGainsOlderHistory', async () => {
    // Given: a session stored with the routine's 30 s duration, with an older completed session in history that makes the recomputation 35 s
    const holdRoutine = row('r', {
      name: 'Core',
      placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'HOLD', targetSets: 3, targetDurationSeconds: 30 }],
    })
    const priorHoldSession = row('a', {
      status: 'COMPLETED',
      routineId: 'r',
      performedOn: '2026-09-23',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          kind: 'HOLD',
          targetSets: 3,
          targetDurationSeconds: 30,
          sets: [30, 30, 30].map((durationSeconds) => ({
            setType: 'WORKING',
            completed: true,
            durationSeconds,
          })),
        },
      ],
    })
    await db.routines.put(holdRoutine)
    await db.workoutSessions.put(priorHoldSession)
    const target = exercise({
      kind: 'HOLD',
      targetSets: 3,
      targetReps: null,
      targetWeightKg: null,
      targetDurationSeconds: 30,
    })

    // When: evaluating the prescription reason
    render(<Probe session={current()} target={target} />)

    // Then: UNAVAILABLE is returned (accepted cost of the pre-F-21 guard)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
  })

  it('should_match_whenTimeRulePrescriptionMatchesDurationRegardlessOfTargetReps', async () => {
    // Given: a HOLD routine entry with targetReps: '10' and targetDurationSeconds: 30
    const holdRoutine = row('r', {
      name: 'Core',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          kind: 'HOLD',
          targetSets: 3,
          targetReps: '10',
          targetDurationSeconds: 30,
        },
      ],
    })
    const priorHoldSession = row('a', {
      status: 'COMPLETED',
      routineId: 'r',
      performedOn: '2026-09-23',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          kind: 'HOLD',
          targetSets: 3,
          targetDurationSeconds: 30,
          sets: [30, 30, 30].map((durationSeconds) => ({
            setType: 'WORKING',
            completed: true,
            durationSeconds,
          })),
        },
      ],
    })
    await db.routines.put(holdRoutine)
    await db.workoutSessions.put(priorHoldSession)

    // Stored exercise targetReps: 10, targetDurationSeconds: 35 (what history prescribes)
    const target = exercise({
      kind: 'HOLD',
      targetSets: 3,
      targetReps: 10,
      targetWeightKg: null,
      targetDurationSeconds: 35,
    })

    // When / Then
    render(<Probe session={current()} target={target} />)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('MATCH')).toBeInTheDocument()
  })

  it('should_beUnavailableWhenStoredTargetRepsIsNull_forDoubleProgressionOnLegacySession', async () => {
    // Given: bodyweight 8-12 routine entry, one prior completed bodyweight session
    const bwRoutine = row('r', {
      name: 'Push',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          kind: 'STRENGTH',
          bodyweight: true,
          targetSets: 3,
          targetReps: '8-12',
        },
      ],
    })
    const priorBwSession = row('a', {
      status: 'COMPLETED',
      routineId: 'r',
      performedOn: '2026-09-23',
      placeId: null,
      exercises: [
        {
          exerciseId: EXERCISE_ID,
          bodyweight: true,
          targetSets: 3,
          targetReps: 8,
          sets: [8, 8, 8].map((reps) => ({
            setType: 'WORKING',
            completed: true,
            reps,
            weightKg: null,
          })),
        },
      ],
    })
    await db.routines.put(bwRoutine)
    await db.workoutSessions.put(priorBwSession)

    // Stored exercise targetReps: null, targetWeightKg: null -> legacy, not drift
    const target = exercise({
      bodyweight: true,
      targetSets: 3,
      targetReps: null,
      targetWeightKg: null,
    })

    // When / Then
    render(<Probe session={current()} target={target} />)
    await waitFor(() => expect(screen.queryByText('LOADING')).not.toBeInTheDocument())
    expect(screen.getByText('UNAVAILABLE')).toBeInTheDocument()
  })

  it('should_match_whenNoHistoryAndTheStartingWeightIsWhatTheSessionFroze', async () => {
    // Given: a first session of the routine, composed with the entry's 80 kg starting weight
    await db.routines.put(row('r', {
      name: 'Push',
      placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'STRENGTH', targetSets: 3, targetReps: '5', targetWeightKg: 80 }],
    }))
    // When / Then: the empty-history prescription carries no weight, but 80 is what was frozen
    render(<Probe session={current()} target={exercise({ targetWeightKg: 80 })} />)
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })

  it('should_match_whenHistoryIsFromAnotherRoutineWithNullWeights_andNothingWasFrozen', async () => {
    // Given: a starting weight on the routine, but a completed session of another routine exists, so
    // the composer used last values (null weights) and froze no weight
    await db.routines.put(row('r', {
      name: 'Push',
      placeId: null,
      exercises: [{ exerciseId: EXERCISE_ID, kind: 'STRENGTH', targetSets: 3, targetReps: '5', targetWeightKg: 80 }],
    }))
    await db.workoutSessions.put(row('a', {
      status: 'COMPLETED',
      routineId: 'other',
      performedOn: '2026-09-23',
      placeId: null,
      exercises: [{
        exerciseId: EXERCISE_ID,
        targetSets: 3,
        targetReps: 5,
        sets: [5, 5, 5].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: null })),
      }],
    }))
    // When / Then
    render(<Probe session={current()} target={exercise({ targetWeightKg: null })} />)
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })

  it('should_prescribeAPoundDefaultStep_when_theAccountUnitIsPounds', async () => {
    // Given: 135 lb (61.23 kg) last time, a lb account, and a session frozen at 140 lb
    localStorage.setItem('reprise.units', 'lb')
    await db.routines.put(routine())
    await db.exercises.put(row('bench', { name: 'Bench', equipment: 'barbell' }))
    await db.workoutSessions.put(prior('a', '2026-09-23', 61.23))
    // When / Then: the same history is a match at +5 lb
    render(<Probe session={current()} target={exercise({ targetWeightKg: 63.5 })} />)
    expect(await screen.findByText('MATCH')).toBeInTheDocument()
  })
  it('should_prescribeTheKgDefaultStep_when_theAccountUnitIsKilograms', async () => {
    // Given: the same history and the same frozen 140 lb session on a kg account
    await db.routines.put(routine())
    await db.exercises.put(row('bench', { name: 'Bench', equipment: 'barbell' }))
    await db.workoutSessions.put(prior('a', '2026-09-23', 61.23))
    // When / Then: +2.5 kg is a different target, so the card drifts
    render(<Probe session={current()} target={exercise({ targetWeightKg: 63.5 })} />)
    expect(await screen.findByText('DRIFT:63.5:63.73')).toBeInTheDocument()
  })
})
