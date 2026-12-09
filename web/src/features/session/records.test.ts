import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'
import { estimatedOneRepMax, poolFor, recordsForSet } from './records'
import { formatRecordValue } from './recordFormat'
import type { RecordHit } from './records'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'

const url = new URL('../../../../contract/personal-records.json', import.meta.url)
const path = url.protocol === 'file:' ? fileURLToPath(url) : url.pathname.replace(/^\/@fs/, '')
const fixture = JSON.parse(readFileSync(path, 'utf-8')) as {
  cases: { name: string; earlier: (Partial<SetDraft> & { fromEarlierSession?: boolean })[]; set: Partial<SetDraft>; expected: RecordHit[] }[]
  pools: { name: string; performedOn: string; set: Partial<SetDraft>; sessions: (Partial<SetDraft> & { performedOn: string })[]; expected: RecordHit[] }[]
  estimates: { weightKg: number; reps: number; expected: number | null }[]
}
const set = (patch: Partial<SetDraft> = {}): SetDraft => ({
  id: 'set', setIndex: 0, setType: 'WORKING', completed: true, weightKg: null, reps: null,
  repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null,
  rir: null, rpe: null, restSeconds: null, note: null, ...patch,
})
const exercise = (sets: SetDraft[], exerciseId: string | null = 'bench'): SessionExerciseDraft => ({
  id: 'entry', exerciseId, customName: null, orderIndex: 0, kind: 'STRENGTH', bodyweight: false,
  supersetGroup: null, targetSets: null, targetReps: null, targetWeightKg: null,
  targetDurationSeconds: null, targetRestSeconds: null, note: null, sets,
})
const session = (patch: Partial<SessionDraft> = {}): SessionDraft => ({
  performedOn: '2026-10-20', startedAt: null, completedAt: null, status: 'COMPLETED',
  placeId: null, durationSeconds: null, perceivedEffort: null, note: null, routineId: null,
  exercises: [exercise([set({ weightKg: 90, reps: 5 })])], ...patch,
})

describe('personal record contract', () => {
  it.each(fixture.cases)('should_matchServerRules_when_$name', (c) => {
    const earlier = c.earlier.map((s) => ({ set: set(s), exerciseId: 'bench', fromEarlierSession: s.fromEarlierSession ?? true }))
    expect(recordsForSet(set(c.set), 'bench', earlier)).toMatchObject(c.expected)
  })
  it.each(fixture.estimates)('should_estimateLikeTheServer_when_weightIs$weightKgAndRepsAre$reps', (c) => {
    expect(estimatedOneRepMax(c.weightKg, c.reps)).toBe(c.expected)
  })
  it('should_carryThePreviousUnroundedBest_when_earlierCurrentSetsRaiseIt', () => {
    const hits = recordsForSet(set({ weightKg: 100, reps: 5 }), 'bench', [
      { exerciseId: 'bench', set: set({ weightKg: 90, reps: 5 }), fromEarlierSession: true },
      { exerciseId: 'bench', set: set({ weightKg: 97.5, reps: 5 }), fromEarlierSession: false },
    ])
    expect(hits).toEqual([
      { type: 'MAX_WEIGHT', value: 100, previous: 97.5 },
      { type: 'EST_1RM', value: 116.67, previous: 113.75 },
    ])
  })
  it('should_ignoreOtherExercisesAndOmittedNulls_when_readingMirroredSets', () => {
    expect(recordsForSet(set({ weightKg: 100, reps: 5 }), 'bench', [
      { exerciseId: 'squat', set: set({ weightKg: 90, reps: 5 }), fromEarlierSession: true },
      { exerciseId: 'bench', set: set({ weightKg: undefined, reps: undefined }), fromEarlierSession: true },
    ])).toEqual([])
  })
})

describe('record pool', () => {
  it.each(fixture.pools)('should_useTheHistoricalPool_when_$name', (c) => {
    const current = session({ performedOn: c.performedOn, exercises: [exercise([set(c.set)])] })
    const sessions = c.sessions.map((s) => session({ performedOn: s.performedOn, exercises: [exercise([set(s)])] }))
    expect(recordsForSet(set(c.set), 'bench', poolFor(sessions, current, 'bench', 0))).toMatchObject(c.expected)
  })

  it('should_includeOnlyEarlierCompletedHistoryAndEarlierCurrentSets_when_judgingAnOldSession', () => {
    const current = session({ performedOn: '2026-10-21', exercises: [exercise([
      set({ id: 'first' }), set({ id: 'unlogged', completed: false }), set({ id: 'target', setIndex: 2 }), set({ id: 'later', setIndex: 3 }),
    ])] })
    const history = [session(), session({ status: 'DRAFT' }), session({ performedOn: '2026-10-22' }),
      session({ performedOn: '2026-10-21' }), session({ exercises: [exercise([set()], 'squat')] }),
      session({ exercises: [exercise([set()], null)] }), session({ exercises: [exercise([set({ completed: false })])] }),
      session({ exercises: [exercise([set({ setType: 'WARMUP' })])] }), current]
    expect(poolFor(history, current, 'bench', 2)).toEqual([
      { exerciseId: 'bench', set: set({ weightKg: 90, reps: 5 }), fromEarlierSession: true },
      { exerciseId: 'bench', set: set({ id: 'first' }), fromEarlierSession: false },
    ])
  })
  it('should_compareStartInstantsAndFallBackToDay_when_datesDifferFromStartOrder', () => {
    const current = session({ startedAt: '2026-10-21T10:00:00Z' })
    const earlier = session({ startedAt: '2026-10-21T10:59:00+01:00' })
    const later = session({ performedOn: '2026-10-19', startedAt: '2026-10-21T11:00:00Z' })
    expect(poolFor([earlier, later, session({ performedOn: '2026-10-22' })], current, 'bench', 0)).toEqual([
      { exerciseId: 'bench', set: earlier.exercises[0]!.sets[0]!, fromEarlierSession: true },
    ])
  })
  it('should_flattenRepeatedExerciseEntriesInOrder_when_buildingTheCurrentPool', () => {
    const current = session({ exercises: [
      { ...exercise([set({ id: 'second' })]), orderIndex: 1 },
      { ...exercise([set({ id: 'first' })]), orderIndex: 0 },
    ] })
    expect(poolFor([], current, 'bench', 1).map((p) => p.set.id)).toEqual(['first'])
  })
})

describe('record display', () => {
  it.each([
    { type: 'EST_1RM', value: 116.67, unit: 'kg', expected: '117 kg' },
    { type: 'EST_1RM', value: 116.67, unit: 'lb', expected: '257 lb' },
    { type: 'EST_1RM', value: 100.46, unit: 'lb', expected: '221 lb' },
    { type: 'MAX_WEIGHT', value: 97.5, unit: 'kg', expected: '97.5 kg' },
    { type: 'MAX_WEIGHT', value: 97.5, unit: 'lb', expected: '215 lb' },
    { type: 'MAX_REPS', value: 1, unit: 'kg', expected: '1 rep' },
    { type: 'MAX_DURATION', value: 125, unit: 'kg', expected: '2:05' },
    { type: 'MAX_DISTANCE', value: 1.25, unit: 'kg', expected: '1.25 km' },
  ] as const)('should_formatTheMetricInAccountUnits_when_$typeIs$valueIn$unit', ({ type, value, unit, expected }) => {
    expect(formatRecordValue({ type, value }, unit)).toBe(expected)
  })
})
