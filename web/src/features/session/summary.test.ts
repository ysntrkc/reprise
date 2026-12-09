import { describe, expect, it } from 'vitest'
import { bestWorkingSet, summarise } from './summary'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'

const set = (patch: Partial<SetDraft> = {}): SetDraft => ({
  id: 'set', setIndex: 0, setType: 'WORKING', completed: true, weightKg: 80, reps: 6,
  repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
  rir: null, rpe: null, restSeconds: null, note: null, ...patch,
})
const exercise = (sets: SetDraft[], patch: Partial<SessionExerciseDraft> = {}): SessionExerciseDraft => ({
  id: 'entry', exerciseId: 'squat', customName: null, orderIndex: 0, kind: 'STRENGTH', bodyweight: false,
  supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null,
  targetDurationSeconds: null, targetRestSeconds: null, note: null, sets, ...patch,
})
const session = (patch: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-10-21', startedAt: '2026-10-21T18:02:00Z', completedAt: '2026-10-21T19:00:00Z',
  status: 'COMPLETED', placeId: null, durationSeconds: null, perceivedEffort: null, note: null,
  routineId: 'lower', exercises: [exercise([set()])], ...patch,
})
const earlier = (sets: SetDraft[] = [set({ weightKg: 77.5 })]) => session({
  performedOn: '2026-10-12', startedAt: '2026-10-12T18:00:00Z', exercises: [exercise(sets)],
})

describe('summarise', () => {
  it('should_countOnlyCompletedWorkingSetsAndVolume_when_summarisingASeededSession', () => {
    const result = summarise(session({ exercises: [exercise([
      set(), set({ setType: 'DROP', weightKg: 60, reps: 8 }),
      set({ setType: 'WARMUP', weightKg: 500 }), set({ completed: false }),
    ])] }), [])
    expect(result).toMatchObject({ durationSeconds: 3480, workingSets: 2, volumeKg: 960, records: [], versusLast: [{ exerciseId: 'squat', change: 'New today' }] })
  })
  it('should_compareWeightThenRepsThenTime_when_theSameRoutineHasAnEarlierCompletedSession', () => {
    expect(summarise(session(), [earlier()]).versusLast).toEqual([
      expect.objectContaining({ exerciseId: 'squat', change: '+2.5 kg' }),
    ])
    expect(summarise(session(), [earlier([set({ reps: 5 })])]).versusLast?.[0]?.change).toBe('+1 rep')
    expect(summarise(session(), [earlier([set()])]).versusLast?.[0]?.change).toBe('Same')
    const hold = exercise([set({ weightKg: null, reps: null, durationSeconds: 65 })], { kind: 'HOLD' })
    expect(summarise(session({ exercises: [hold] }), [earlier([set({ weightKg: null, reps: null, durationSeconds: 60 })])]).versusLast?.[0]?.change).toBe('+5 s')
  })
  it.each([
    [null, 10, 'kg', '+10 kg'], [undefined, 10, 'kg', '+10 kg'],
    [10, null, 'kg', '−10 kg'], [10, undefined, 'kg', '−10 kg'],
    [null, 10, 'lb', '+22 lb'], [10, null, 'lb', '−22 lb'],
  ] as const)('should_compareLoadBeforeReps_when_weightChangesFrom%sTo%sIn%s', (oldWeight, weight, unit, expected) => {
    const current = session({ exercises: [exercise([set({ weightKg: weight, reps: 5 })], { bodyweight: true })] })
    expect(summarise(current, [earlier([set({ weightKg: oldWeight, reps: 8 })])], unit).versusLast?.[0]?.change).toBe(expected)
  })
  it('should_skipComparison_when_thereIsNoRoutineIncludingAnOmittedServerNull', () => {
    expect(summarise(session({ routineId: null }), [earlier()]).versusLast).toBeNull()
    expect(summarise(session({ routineId: undefined }), []).versusLast).toBeNull()
  })
  it('should_keepTheRecordsItSetThen_when_anOldSessionHasSinceBeenBeaten', () => {
    const result = summarise(session(), [earlier(), session({ performedOn: '2026-10-22', startedAt: '2026-10-22T10:00:00Z', exercises: [exercise([set({ weightKg: 200 })])] })])
    expect(result.records).toEqual([expect.objectContaining({ exerciseId: 'squat', type: 'EST_1RM', value: 96, previous: 93 })])
  })
  it('should_useVolumeBeforeRepsAndAggregateRepeatedEntries_when_onlyVolumeIsBeaten', () => {
    const current = session({ exercises: [exercise([set()]), exercise([set()], { id: 'second', orderIndex: 1 })] })
    expect(summarise(current, [earlier([set()])]).records).toEqual([
      expect.objectContaining({ exerciseId: 'squat', type: 'MAX_VOLUME', value: 960, previous: 480 }),
    ])
  })
  it('should_doublePerSideVolumeForRecords_when_matchingTheAnalyticsRule', () => {
    const current = session({ exercises: [exercise([set({ perSide: true })])] })
    expect(summarise(current, [earlier([set()])]).records[0]).toMatchObject({ type: 'MAX_VOLUME', value: 960 })
  })
  it('should_ignoreLaterDraftAndOtherRoutineSessions_when_selectingTheLastComparison', () => {
    const history = [earlier(), session({ status: 'DRAFT' }), earlier([set({ weightKg: 99 })])]
    history[2]!.routineId = 'other'
    expect(summarise(session(), history).versusLast?.[0]?.change).toBe('+2.5 kg')
  })
  it('should_formatTheChangeInPounds_when_theAccountUsesPounds', () => {
    expect(summarise(session(), [earlier()], 'lb').versusLast?.[0]?.change).toBe('+5.5 lb')
  })
  it('should_showUnknownDurationAndNewExercises_when_timestampsAndEarlierSetsAreAbsent', () => {
    expect(summarise(session({ startedAt: null }), []).durationSeconds).toBeNull()
    expect(summarise(session(), [earlier([])]).versusLast?.[0]?.change).toBe('New today')
    expect(summarise(session({ exercises: [exercise([set({ completed: false })])] }), [earlier()]).versusLast).toEqual([])
  })
  it('should_pickTheTopWeightBeforeRepsAndIgnoreWarmups_when_comparingBestSets', () => {
    const current = session({ exercises: [exercise([
      set({ weightKg: 50, reps: 30 }), set({ weightKg: 80, reps: 6 }),
      set({ weightKg: 200, setType: 'WARMUP' }), set({ weightKg: 180, completed: false }),
    ])] })
    expect(bestWorkingSet(current, 'squat')).toMatchObject({ weightKg: 80, reps: 6 })
    expect(summarise(current, [earlier([set({ weightKg: 82.5 })])]).versusLast?.[0]?.change).toBe('−2.5 kg')
  })
  it('should_keepThePreviousSessionBaseline_when_severalSetsImproveTheSameRecord', () => {
    const current = session({ exercises: [exercise([set(), set({ weightKg: 90 })])] })
    expect(summarise(current, [earlier()]).records).toEqual([
      expect.objectContaining({ exerciseId: 'squat', type: 'EST_1RM', value: 108, previous: 93 }),
    ])
  })
  it('should_requireEarlierValuesOfEachType_when_historyOnlyContainsUnweightedReps', () => {
    const result = summarise(session(), [earlier([set({ weightKg: null, reps: 6 })])])
    expect(result.records).toEqual([])
  })
})
