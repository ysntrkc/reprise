import { describe, expect, it } from 'vitest'
import type { HistoryEntry } from '../session/history'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from '../session/types'
import { lastTimeFor, recentExerciseIds } from './usage'

const set = (overrides: Partial<SetDraft> = {}): SetDraft => ({
  id: 's', setIndex: 0, setType: 'WORKING', reps: 10, repsLabel: null, weightKg: 30, perSide: false,
  durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null,
  completed: true, note: null, ...overrides,
})

const ex = (exerciseId: string | null, orderIndex: number, sets: SetDraft[] = [set()]): SessionExerciseDraft => ({
  id: `e${orderIndex}`, exerciseId, customName: null, orderIndex, kind: 'STRENGTH', bodyweight: false,
  supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null,
  targetDurationSeconds: null, targetRestSeconds: null, note: null, sets,
})

const entry = (id: string, performedOn: string, exercises: SessionExerciseDraft[], overrides: Partial<SessionDraft> = {}): HistoryEntry => ({
  id, version: 1,
  draft: {
    performedOn, placeId: 'p1', status: 'COMPLETED', startedAt: null, completedAt: null,
    durationSeconds: null, perceivedEffort: null, note: null, routineId: null, exercises, ...overrides,
  },
})

describe('recentExerciseIds', () => {
  it('should_returnTheLastFiveDistinctExercisesNewestFirst_when_sessionsRepeatThem', () => {
    // given
    const entries = [
      entry('a', '2026-10-01', [ex('x1', 0), ex('x2', 1)]),
      entry('b', '2026-10-03', [ex('x2', 0), ex('x3', 1), ex(null, 2)]),
      entry('c', '2026-10-05', [ex('x4', 0), ex('x5', 1), ex('x6', 2)]),
    ]

    // when / then
    expect(recentExerciseIds(entries, 5)).toEqual(['x4', 'x5', 'x6', 'x2', 'x3'])
  })
})

describe('lastTimeFor', () => {
  it('should_returnTheMostRecentCompletedSessionsDoneSets_when_theExerciseWasDone', () => {
    // given
    const entries = [
      entry('a', '2026-10-01', [ex('x', 0, [set({ weightKg: 20 })])]),
      entry('b', '2026-10-06', [ex('x', 0, [
        set({ setIndex: 0, weightKg: 10, setType: 'WARMUP' }),
        set({ setIndex: 1, weightKg: 30 }),
        set({ setIndex: 2, weightKg: 30, reps: 9 }),
        set({ setIndex: 3, weightKg: 30, completed: false }),
      ])]),
      entry('c', '2026-10-08', [ex('x', 0, [set()])], { status: 'DRAFT' }),
    ]

    // when
    const last = lastTimeFor(entries, 'x')

    // then
    expect(last).toMatchObject({ performedOn: '2026-10-06', placeId: 'p1' })
    expect(last?.sets.map((s) => [s.weightKg, s.reps])).toEqual([[30, 10], [30, 9]])
  })

  it('should_beNull_when_theExerciseWasNeverCompleted', () => {
    expect(lastTimeFor([entry('a', '2026-10-01', [ex('y', 0)])], 'x')).toBeNull()
  })
})
