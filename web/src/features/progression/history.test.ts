import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { baseWeight, historyFor, missStreak, sessionsBefore } from './history'


const row = (id: string, routineId: string | null, performedOn: string, exercises: unknown[], status = 'COMPLETED'): MirroredRow => ({
  id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
  data: { routineId, performedOn, status, exercises },
})
const entry = (weightKg: number | null, setType = 'WORKING') => ({ exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false,
  targetSets: 1, targetReps: 5, sets: [{ setType, weightKg, reps: 5, completed: true }] })

describe('historyFor', () => {
  it('should_preferRoutineThenNewestId_when_selectingHistory', () => {
    // Given: a newer global entry, same-day ties, and a draft
    const rows = [row('a', 'r', '2026-09-24', [entry(100)]), row('b', 'r', '2026-09-24', [entry(102)]),
      row('z', 'other', '2026-09-25', [entry(200)]), row('zz', 'r', '2026-09-26', [entry(300)], 'DRAFT')]
    // When / Then
    expect(historyFor(rows, 'r', 'bench').entries.map((e) => e.sessionId)).toEqual(['b', 'a'])
    expect(historyFor(rows, 'new', 'bench').entries[0]?.sessionId).toBe('z')
  })
  it('should_flagLatestRepeatedEntry_when_sameExerciseAppearsTwice', () => {
    // Given / When / Then
    expect(historyFor([row('a', 'r', '2026-09-24', [entry(100), entry(100)])], 'r', 'bench').repeated).toBe(true)
  })
  it('should_ignoreWarmupAndDropButCountFailure_when_parsingSets', () => {
    // Given
    const sets = [{ setType: 'WORKING', weightKg: 10, reps: 5, completed: true },
      { setType: 'WARMUP', weightKg: 20, reps: 5, completed: true },
      { setType: 'DROP', weightKg: 30, reps: 5, completed: true },
      { setType: 'FAILURE', weightKg: 40, reps: 5, completed: true }]
    // When / Then
    expect(historyFor([row('a', 'r', '2026-09-24', [{ ...entry(10), sets }])], 'r', 'bench').entries[0]?.countedSets.map((s) => s.weightKg)).toEqual([10, 40])
  })
  it('should_skipZeroSetsAndRejectZeroOrNullWeight_when_findingBase', () => {
    // Given
    const rows = [row('c', 'r', '2026-09-26', [{ ...entry(100), sets: [] }]), row('b', 'r', '2026-09-25', [entry(100)])]
    // When / Then
    expect(baseWeight(historyFor(rows, 'r', 'bench').entries)).toMatchObject({ kind: 'BASE', weightKg: 100 })
    for (const weight of [0, null]) expect(baseWeight(historyFor([row('a', 'r', '2026-09-24', [entry(weight)])], 'r', 'bench').entries)).toEqual({ kind: 'NONE' })
    const bwEntry = { exerciseId: 'bench', kind: 'STRENGTH', bodyweight: true, targetSets: 1, targetReps: 5,
      sets: [{ setType: 'WORKING', weightKg: null, reps: 5, completed: true }] }
    expect(baseWeight(historyFor([row('bw', 'r', '2026-09-24', [bwEntry])], 'r', 'bench').entries)).toMatchObject({ kind: 'BASE', weightKg: 0 })
  })
  it('should_normaliseAbsentLegacyFields_when_theServerOmittedNulls', () => {
    // Given: pre-V15/V21 target keys absent
    const parsed = historyFor([row('a', 'r', '2026-09-24', [{ exerciseId: 'bench', sets: [{ setType: 'WORKING', completed: true }] }])], 'r', 'bench')
    // When / Then
    expect(parsed.entries[0]).toMatchObject({ targetSets: null, targetReps: null, targetDurationSeconds: null })
    expect(parsed.entries[0]?.countedSets[0]?.weightKg).toBeNull()
  })
  it('should_keepOnlyNumericFrozenPerSetPlans_when_parsingHistory', () => {
    // Given: server nulls are omitted, and label elements must never be coerced into a progression target.
    const numeric = { ...entry(100), targetSetReps: ['12', '10', '8'] }
    const label = { ...entry(100), targetSetReps: ['12', '10', 'AMRAP'] }

    // When / Then
    expect(historyFor([row('a', 'r', '2026-09-24', [numeric])], 'r', 'bench').entries[0]?.targetSetReps).toEqual([12, 10, 8])
    expect(historyFor([row('b', 'r', '2026-09-25', [label])], 'r', 'bench').entries[0]?.targetSetReps).toBeNull()
    expect(historyFor([row('c', 'r', '2026-09-26', [entry(100)])], 'r', 'bench').entries[0]?.targetSetReps).toBeNull()
  })
  it('should_derivePerSideFromCountedSetsOnly_when_warmupHasPerSideTrue', () => {
    // Given: a warmup set with perSide true, but working set with perSide false
    const sets = [
      { setType: 'WARMUP', weightKg: 10, reps: 5, completed: true, perSide: true },
      { setType: 'WORKING', weightKg: 20, reps: 5, completed: true, perSide: false },
    ]
    const rows = [row('a', 'r', '2026-09-24', [{ exerciseId: 'bench', sets }])]
    // When / Then
    expect(historyFor(rows, 'r', 'bench').entries[0]?.perSide).toBe(false)
  })
  it('should_skipMalformedRows_when_theMirrorContainsAnUnreadableAggregate', () => {
    // Given / When / Then
    expect(historyFor([
      row('x', 'r', 'bad date', [entry(100)]),
      row('y', 'r', '2026-99-99', [entry(100)]),
      row('a', 'r', '2026-09-24', [entry(100)]),
    ], 'r', 'bench').entries).toHaveLength(1)
  })
})

describe('missStreak', () => {
  it('should_skipUnjudgedAtSameBaseButBreakAtDifferentBase_when_countingMisses', () => {
    // Given: MISS, UNJUDGED, MISS at 100; same-base UNJUDGED contributes zero
    const rows = [row('c', 'r', '2026-09-26', [{ ...entry(100), targetReps: 5, sets: [{ ...entry(100).sets[0], reps: 4 }] }]),
      row('b', 'r', '2026-09-25', [{ ...entry(100), targetReps: undefined }]),
      row('a', 'r', '2026-09-24', [{ ...entry(100), sets: [{ ...entry(100).sets[0], reps: 4 }] }])]
    // When / Then
    expect(missStreak('LINEAR', historyFor(rows, 'r', 'bench').entries, 100)).toBe(2)
    const different = row('b', 'r', '2026-09-25', [{ ...entry(102), targetReps: undefined }])
    expect(missStreak('LINEAR', historyFor([rows[0]!, different, rows[2]!], 'r', 'bench').entries, 100)).toBe(1)
  })
  it('should_breakTimeMissStreakOnUnjudgedAtDifferentDuration_when_countingMisses', () => {
    // Given: TIME base 30; newest MISS@30, unjudged with sets at 45 s, oldest MISS@30
    const plankEntry = (targetDurationSeconds: number | null, durationSeconds: number) => ({
      exerciseId: 'plank',
      targetDurationSeconds,
      sets: [{ setType: 'WORKING', durationSeconds, completed: true }],
    })
    const rows = [
      row('c', 'r', '2026-09-26', [plankEntry(30, 25)]),
      row('b', 'r', '2026-09-25', [plankEntry(null, 45)]),
      row('a', 'r', '2026-09-24', [plankEntry(30, 25)]),
    ]
    // When / Then: 45 s breaks the streak; 30 s skips and counts both misses
    expect(missStreak('TIME', historyFor(rows, 'r', 'plank').entries, 30)).toBe(1)
    const sameDuration = row('b', 'r', '2026-09-25', [plankEntry(null, 30)])
    expect(missStreak('TIME', historyFor([rows[0]!, sameDuration, rows[2]!], 'r', 'plank').entries, 30)).toBe(2)
  })
})

describe('sessionsBefore', () => {
  it('should_filterByDateAndIdCut_when_selectingSessionsBeforeCut', () => {
    // Given
    const older = row('a', 'r', '2026-09-23', [])
    const sameEarlierId = row('b', 'r', '2026-09-24', [])
    const sameLaterId = row('d', 'r', '2026-09-24', [])
    const newer = row('e', 'r', '2026-09-25', [])
    const rows = [older, sameEarlierId, sameLaterId, newer]

    // When / Then: a row dated after the cut is excluded
    expect(sessionsBefore(rows, '2026-09-24', 'c')).not.toContain(newer)

    // a same-day row is kept with id == null
    const withNullId = sessionsBefore(rows, '2026-09-24', null)
    expect(withNullId).toEqual([older, sameEarlierId, sameLaterId])

    // and kept/excluded by id comparison otherwise
    const withIdCut = sessionsBefore(rows, '2026-09-24', 'c')
    expect(withIdCut).toEqual([older, sameEarlierId])
  })
})


