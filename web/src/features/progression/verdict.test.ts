import { describe, expect, it } from 'vitest'
import { judge, judgePyramid } from './verdict'
import type { HistoryEntry } from './history'

const set = (overrides = {}) => ({ reps: 5, weightKg: 100, durationSeconds: 30, completed: true, ...overrides })
const entry = (overrides: Partial<HistoryEntry> = {}): HistoryEntry => ({ sessionId: 'a', performedOn: '2026-09-24',
  targetSets: 3, targetReps: 5, targetSetReps: null, targetDurationSeconds: 30, perSide: false, bodyweight: false,
  countedSets: [set(), set(), set()], ...overrides })

describe('judge', () => {
  it('should_beUnjudgedBeforeCheckingZeroSets_when_targetIsAbsent', () => {
    // Given / When / Then: null target wins even for freehand zero sets
    expect(judge('LINEAR', entry({ targetReps: null, countedSets: [] }))).toEqual({ kind: 'UNJUDGED' })
    expect(judge('TIME', entry({ targetDurationSeconds: null, countedSets: [] }))).toEqual({ kind: 'UNJUDGED' })
  })
  it('should_missZeroSets_when_aFrozenTargetExists', () => {
    // Given / When / Then: success criterion 6
    expect(judge('DOUBLE', entry({ countedSets: [] }))).toEqual({ kind: 'MISS', cause: { type: 'ZERO_SETS' } })
  })
  it('should_reportTheFirstUncompletedSet_when_aSetWasSkipped', () => {
    // Given / When / Then
    expect(judge('LINEAR', entry({ countedSets: [set(), set({ completed: false }), set()] }))).toEqual({ kind: 'MISS', cause: { type: 'UNCOMPLETED', setNumber: 2 } })
  })
  it('should_reportShortSets_when_fewerThanPrescribedWereCompleted', () => {
    // Given / When / Then
    expect(judge('LINEAR', entry({ countedSets: [set(), set()] }))).toEqual({ kind: 'MISS', cause: { type: 'SHORT_SETS', completed: 2, target: 3 } })
  })
  it('should_reportNumericAndLabelReps_when_belowTarget', () => {
    // Given / When / Then
    for (const reps of [4, null]) expect(judge('DOUBLE', entry({ countedSets: [set({ reps }), set(), set()] }))).toEqual({ kind: 'MISS', cause: { type: 'REPS_BELOW', setNumber: 1, reps, target: 5 } })
  })
  it('should_reportNumericAndNullDuration_when_belowTarget', () => {
    // Given / When / Then
    for (const seconds of [29, null]) expect(judge('TIME', entry({ countedSets: [set({ durationSeconds: seconds }), set(), set()] }))).toEqual({ kind: 'MISS', cause: { type: 'DURATION_BELOW', setNumber: 1, seconds, target: 30 } })
  })
  it('should_hitWithoutSetCountTarget_when_allPresentTargetsPass', () => {
    // Given / When / Then
    expect(judge('LINEAR', entry({ targetSets: null }))).toEqual({ kind: 'HIT' })
    expect(judge('TIME', entry())).toEqual({ kind: 'HIT' })
  })
})

describe('PYRAMID verdict', () => {
  it('should_judgeOnlyTheFrozenPlanSets_when_eachSetHasItsOwnTarget', () => {
    const plan = [12, 10, 8]
    const pyramid = (reps: Array<number | null>, overrides: Partial<HistoryEntry> = {}) => entry({
      targetReps: null,
      targetSetReps: plan,
      countedSets: reps.map((value) => set({ reps: value })),
      ...overrides,
    })

    expect(judgePyramid(entry({ targetReps: null, targetSetReps: null, countedSets: [] }))).toEqual({ kind: 'UNJUDGED' })
    expect(judgePyramid(pyramid([]))).toEqual({ kind: 'MISS', cause: { type: 'ZERO_SETS' } })
    expect(judgePyramid(pyramid([12, 10, 8], { countedSets: [set({ reps: 12, completed: false }), set({ reps: 10 }), set({ reps: 8 })] }))).toEqual({ kind: 'MISS', cause: { type: 'UNCOMPLETED', setNumber: 1 } })
    expect(judgePyramid(pyramid([12, 10]))).toEqual({ kind: 'MISS', cause: { type: 'SHORT_SETS', completed: 2, target: 3 } })
    expect(judgePyramid(pyramid([12, 10, 6]))).toEqual({ kind: 'MISS', cause: { type: 'REPS_BELOW', setNumber: 3, reps: 6, target: 8 } })
    expect(judgePyramid(pyramid([12, 10, 8, 5], { countedSets: [set({ reps: 12 }), set({ reps: 10 }), set({ reps: 8 }), set({ reps: 5, completed: false })] }))).toEqual({ kind: 'HIT' })
  })
})
