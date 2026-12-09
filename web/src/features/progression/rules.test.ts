import { describe, expect, it, vi } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { ruleFor } from './rules'
import { prescribe, type PrescriptionContext } from './prescribe'

const row = (id: string, data: Record<string, unknown>): MirroredRow => ({ id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data })
const exercise = (overrides: Record<string, unknown> = {}) => ({ exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false,
  targetSets: 3, targetReps: 5, sets: [5, 5, 5].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: 100 })), ...overrides })
const session = (id: string, performedOn: string, logged: Record<string, unknown>, routineId = 'r') =>
  row(id, { status: 'COMPLETED', routineId, performedOn, placeId: null, exercises: [logged] })
const context = (sessions: MirroredRow[] = [], overrides: Partial<PrescriptionContext> = {}): PrescriptionContext => ({
  routineId: 'r', routineEntries: [{ exerciseId: 'bench' }], placeId: null, sessions, places: [], unit: 'kg',
  exercises: [row('bench', { name: 'Bench', equipment: 'barbell' })], ...overrides,
})
const strength = (targetReps = '5') => ({ exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps })

describe('ruleFor', () => {
  it('should_selectEveryRuleOrNone_when_targetShapeChanges', () => {
    // Given / When / Then: every §5.4 row, including server-equivalent strict parse
    expect(ruleFor(strength('5'))).toEqual({ rule: 'LINEAR', reps: 5 })
    expect(ruleFor(strength('8-12'))).toEqual({ rule: 'DOUBLE', lo: 8, hi: 12 })
    expect(ruleFor({ exerciseId: 'bench', kind: 'HOLD', targetDurationSeconds: 30 })).toEqual({ rule: 'TIME', durationSeconds: 30 })
    expect(ruleFor({ exerciseId: 'bench', kind: 'CARDIO', targetDurationSeconds: 60 })).toEqual({ rule: 'TIME', durationSeconds: 60 })
    for (const targetReps of ['AMRAP', '8/leg', ' 5', '0', '12-8', '8-8'])
      expect(ruleFor(strength(targetReps)).rule).toBe('NONE')
    expect(ruleFor({ ...strength(), customName: 'Freehand', exerciseId: null }).rule).toBe('NONE')
    expect(ruleFor({ kind: 'STRENGTH', targetReps: '5' }).rule).toBe('NONE')
    expect(ruleFor({ ...strength('5'), targetSetReps: ['6', '5', 'AMRAP'] })).toEqual({ rule: 'NONE' })
  })

  it('should_selectPyramidOnly_when_everyPerSetTargetIsANumericCount', () => {
    // Given: numeric per-set reps define a pyramid; labels and ranges remain unprogressed.
    const pyramid = { ...strength(), targetSetReps: ['12', '10', '8'], targetReps: null }

    // When / Then: an editable routine's shape decides the rule before any history exists.
    expect(ruleFor(pyramid)).toEqual({ rule: 'PYRAMID', setReps: [12, 10, 8] })
    expect(ruleFor({ ...pyramid, targetSetReps: ['12', '10', 'AMRAP'] }).rule).toBe('NONE')
    expect(ruleFor({ ...pyramid, targetSetReps: ['8-10', '6-8'] }).rule).toBe('NONE')
    expect(ruleFor({ ...pyramid, customName: 'Freehand', exerciseId: null }).rule).toBe('NONE')
    expect(ruleFor({ ...pyramid, targetSetReps: [] }).rule).toBe('NONE')
  })
})

describe('prescribe', () => {
  it('should_compose102Point5WithAuditableReason_when_linearHitAt100', () => {
    // Given: success criterion 1
    const result = prescribe(strength(), context([session('a', '2026-09-24', exercise())]))
    // When / Then
    expect(result).toMatchObject({ rule: 'LINEAR', weightKg: 102.5, reps: 5, reason: { code: 'LINEAR_UP', fromKg: 100, toKg: 102.5, reps: 15 } })
  })
  it('should_deloadTo90_when_threeConsecutiveSessionsMissAt100', () => {
    // Given: success criterion 2
    const failed = exercise({ sets: [{ setType: 'WORKING', completed: true, reps: 4, weightKg: 100 }] })
    const rows = ['24', '25', '26'].map((day) => session(day, `2026-09-${day}`, failed))
    // When / Then
    expect(prescribe(strength(), context(rows))).toMatchObject({ weightKg: 90, reason: { code: 'DELOAD' } })
  })
  it('should_resetMissStreakOnHit_andSkipSameBaseUnjudged', () => {
    // Given: a miss, then a hit, then a miss; and a separate same-base unjudged between misses
    const miss = exercise({ sets: [{ setType: 'WORKING', completed: false, reps: 4, weightKg: 100 }] })
    const hit = exercise()
    const first = session('a', '2026-09-24', miss)
    const last = session('c', '2026-09-26', miss)
    // When / Then: the hit breaks the streak
    expect(prescribe(strength(), context([first, session('b', '2026-09-25', hit), last])).evidence?.missStreak).toBe(1)
    const unjudged = exercise({ targetReps: undefined })
    expect(prescribe(strength(), context([first, session('b', '2026-09-25', unjudged), last])).evidence?.missStreak).toBe(2)
  })
  it('should_advanceRepsTo10_when_doubleHitHasLowestNine', () => {
    // Given: success criterion 3
    const logged = exercise({ targetReps: 9, sets: [10, 10, 9].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: 20 })) })
    // When / Then
    expect(prescribe(strength('8-12'), context([session('a', '2026-09-24', logged)]))).toMatchObject({ weightKg: 20, reps: 10, reason: { code: 'DOUBLE_REPS_UP' } })
  })
  it('should_advanceDoubleWeightAndResetReps_when_topOfRangeWasHit', () => {
    // Given: all three sets reach 12 at 20 kg
    const logged = exercise({ targetReps: 12, sets: [12, 12, 12].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: 20 })) })
    // When / Then
    expect(prescribe(strength('8-12'), context([session('a', '2026-09-24', logged)]))).toMatchObject({ weightKg: 22.5, reps: 8, reason: { code: 'DOUBLE_WEIGHT_UP' } })
  })
  it('should_holdDoubleRepsThenDeload_when_threeTargetsWereMissed', () => {
    // Given: three sessions at 20 kg miss frozen target 10
    const logged = exercise({ targetReps: 10, sets: [{ setType: 'WORKING', completed: true, reps: 9, weightKg: 20 }] })
    const rows = ['24', '25', '26'].map((d) => session(d, `2026-09-${d}`, logged))
    // When / Then
    expect(prescribe(strength('8-12'), context(rows.slice(0, 1)))).toMatchObject({ weightKg: 20, reps: 10, reason: { code: 'HOLD_MISS' } })
    expect(prescribe(strength('8-12'), context(rows))).toMatchObject({ weightKg: 17.5, reps: 8, reason: { code: 'DELOAD' } })
  })
  it('should_advanceHoldTo35_when_thirtySecondsWasCompleted', () => {
    // Given: success criterion 4
    const logged = exercise({ kind: 'HOLD', targetReps: null, targetDurationSeconds: 30,
      sets: [30, 30, 30].map((durationSeconds) => ({ setType: 'WORKING', completed: true, durationSeconds, weightKg: null })) })
    // When / Then
    expect(prescribe({ exerciseId: 'bench', kind: 'HOLD', targetDurationSeconds: 30 }, context([session('a', '2026-09-24', logged)]))).toMatchObject({ durationSeconds: 35, reason: { code: 'TIME_UP' } })
  })
  it('should_holdThenDeloadTime_when_threeTimedTargetsAreMissed', () => {
    // Given: a HOLD at 30 s; each session logs 25 s
    const logged = exercise({ kind: 'HOLD', targetReps: null, targetDurationSeconds: 30,
      sets: [{ setType: 'WORKING', completed: true, durationSeconds: 25, weightKg: null }] })
    const rows = ['24', '25', '26'].map((d) => session(d, `2026-09-${d}`, logged))
    // When / Then
    expect(prescribe({ exerciseId: 'bench', kind: 'HOLD', targetDurationSeconds: 30 }, context(rows.slice(0, 1)))).toMatchObject({ durationSeconds: 30, reason: { code: 'HOLD_MISS' } })
    expect(prescribe({ exerciseId: 'bench', kind: 'HOLD', targetDurationSeconds: 30 }, context(rows))).toMatchObject({ durationSeconds: 25, reason: { code: 'DELOAD' } })
  })
  it('should_holdOrPrescribeLowReps_when_lastSessionWasUnjudged', () => {
    // Given: legacy session without frozen target
    const result = prescribe(strength('8-12'), context([session('a', '2026-09-24', exercise({ targetReps: undefined }))]))
    // When / Then
    expect(result).toMatchObject({ weightKg: 100, reps: 8, reason: { code: 'UNJUDGED' } })
    const timed = exercise({ kind: 'HOLD', targetReps: null, targetDurationSeconds: undefined,
      sets: [{ setType: 'WORKING', completed: true, durationSeconds: 30, weightKg: null }] })
    expect(prescribe({ exerciseId: 'bench', kind: 'HOLD', targetDurationSeconds: 30 }, context([session('t', '2026-09-24', timed)]))).toMatchObject({ durationSeconds: 30, reason: { code: 'UNJUDGED' } })
  })
  it('should_holdAtTheFloor_when_weightOrCardioDeloadCannotDescend', () => {
    // Given: three misses at tiny load and at 30 seconds with a 60-second cardio step
    const failedWeight = exercise({ sets: [{ setType: 'WORKING', completed: false, reps: 0, weightKg: 1 }] })
    const rows = ['24', '25', '26'].map((d) => session(d, `2026-09-${d}`, failedWeight))
    // When / Then
    expect(prescribe(strength(), context(rows))).toMatchObject({ weightKg: 1, reason: { code: 'HOLD_MISS', atFloor: true } })
    const failedTime = exercise({ kind: 'CARDIO', targetReps: null, targetDurationSeconds: 30,
      sets: [{ setType: 'WORKING', completed: false, durationSeconds: 20, weightKg: null }] })
    expect(prescribe({ exerciseId: 'bench', kind: 'CARDIO', targetDurationSeconds: 30 }, context(rows.map((r) => session(r.id, String(r.data.performedOn), failedTime))))).toMatchObject({ durationSeconds: 30, reason: { code: 'HOLD_MISS', atFloor: true } })
  })
  it('should_notAdvanceWithoutCountedSets_when_zeroSetsAreLogged', () => {
    // Given: latest skipped, prior base 100; success criterion 6
    const rows = [session('b', '2026-09-25', exercise({ sets: [] })), session('a', '2026-09-24', exercise())]
    // When / Then
    expect(prescribe(strength(), context(rows))).toMatchObject({ weightKg: 100, reason: { code: 'HOLD_MISS' } })
  })
  it('should_prescribeRepsButNoWeight_when_historyWeightIsZeroOrNull', () => {
    // Given: review focus 5
    for (const weightKg of [0, null]) {
      const logged = exercise({ sets: [{ setType: 'WORKING', completed: true, reps: 5, weightKg }] })
      // When / Then
      expect(prescribe(strength(), context([session('a', '2026-09-24', logged)]))).toMatchObject({ weightKg: null, reps: 5, reason: { code: 'FIRST_TIME' } })
    }
  })
  it('should_neverProduceNaNOrThrow_when_legacyRowsOmitTargetsAndWeight', () => {
    // Given: pre-V15/V21 omitted keys, followed by a row Zod cannot parse
    const legacy = session('a', '2026-09-24', { exerciseId: 'bench', kind: 'STRENGTH',
      sets: [{ setType: 'WORKING', completed: true, reps: 5 }] })
    const corrupt = row('bad', { status: 'COMPLETED', performedOn: 'not-a-date', exercises: [] })
    // When / Then
    const result = prescribe(strength(), context([legacy, corrupt]))
    expect(result).toMatchObject({ reps: 5, weightKg: null, reason: { code: 'FIRST_TIME' } })
    expect(Number.isNaN(result.weightKg)).toBe(false)
  })
  it('should_returnNoneForRepeatedOrMixedAndFallbackToGlobal_when_routineHistoryIsAbsent', () => {
    // Given / When / Then
    expect(prescribe(strength(), context([session('a', '2026-09-24', exercise())], { routineEntries: [strength(), strength()] }))).toMatchObject({ rule: 'NONE', reason: { code: 'REPEATED_EXERCISE' } })
    expect(prescribe(strength(), context([row('a', { status: 'COMPLETED', performedOn: '2026-09-24', routineId: 'r', exercises: [exercise(), exercise()] })]))).toMatchObject({ rule: 'NONE', reason: { code: 'REPEATED_EXERCISE' } })
    const mixed = exercise({ sets: [100, 102].map((weightKg) => ({ setType: 'WORKING', completed: true, reps: 5, weightKg })) })
    expect(prescribe(strength(), context([session('a', '2026-09-24', mixed)]))).toMatchObject({ rule: 'NONE', reason: { code: 'MIXED_WEIGHTS' } })
    expect(prescribe(strength(), context([session('a', '2026-09-24', exercise(), 'other')]))).toMatchObject({ weightKg: 102.5 })
  })
  it('should_coverBodyweightAndDropFailurePaths_when_judging', () => {
    // Given / When / Then: bodyweight no added load cannot LINEAR advance
    const noLoad = exercise({ bodyweight: true, sets: [{ setType: 'WORKING', completed: true, reps: 5, weightKg: null }] })
    expect(prescribe({ ...strength(), bodyweight: true }, context([session('a', '2026-09-24', noLoad)]))).toMatchObject({ rule: 'NONE' })
    const top = exercise({ bodyweight: true, targetReps: 12, sets: [12, 12, 12].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: null })) })
    expect(prescribe({ ...strength('8-12'), bodyweight: true }, context([session('a', '2026-09-24', top)]))).toMatchObject({ weightKg: null, reps: 12, reason: { code: 'TOP_OF_RANGE_BODYWEIGHT' } })
    const progressBw = exercise({ bodyweight: true, targetReps: 9, sets: [9, 9, 9].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: null })) })
    expect(prescribe({ ...strength('8-12'), bodyweight: true }, context([session('a', '2026-09-24', progressBw)]))).toMatchObject({ weightKg: null, reps: 10, reason: { code: 'DOUBLE_REPS_UP' } })
    const added = exercise({ bodyweight: true, sets: [5, 5, 5].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: 20 })) })
    expect(prescribe({ ...strength(), bodyweight: true }, context([session('a', '2026-09-24', added)]))).toMatchObject({ weightKg: 22.5, reason: { code: 'LINEAR_UP', source: { tier: 'DEFAULT' } } })
    const withDrop = exercise({ sets: [...exercise().sets as unknown[], { setType: 'DROP', completed: false, reps: 1, weightKg: 20 }] })
    expect(prescribe(strength(), context([session('a', '2026-09-24', withDrop)]))).toMatchObject({ weightKg: 102.5 })
    const withFailure = exercise({ sets: [{ setType: 'FAILURE', completed: false, reps: 4, weightKg: 100 }] })
    expect(prescribe(strength(), context([session('a', '2026-09-24', withFailure)]))).toMatchObject({ weightKg: 100, reason: { code: 'HOLD_MISS' } })
  })
  it('should_fallBackToNoneAndWarn_when_anInternalExceptionOccurs', () => {
    // Given: a malformed access that throws inside the top-level guard
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    // When: a null context is a deliberate runtime corruption, not a TypeScript caller
    const result = prescribe(strength(), null as unknown as PrescriptionContext)
    // Then
    expect(result).toMatchObject({ rule: 'NONE', reason: { code: 'NO_RULE' } })
    expect(warn).toHaveBeenCalled()
    warn.mockRestore()
  })
  it('should_usePerSideFromBaseEntry_when_latestSessionHasZeroCountedSets', () => {
    // Given: a perSide exercise; earlier sessions establish learned jump of 2 kg (20, 22, 24 kg)
    const placeRow = row('gym', { name: 'Gym', mode: 'OPEN', equipment: [] })
    const sessionWithWeight = (id: string, date: string, weightKg: number, completed = true, reps = 5) =>
      row(id, {
        status: 'COMPLETED',
        routineId: 'r',
        performedOn: date,
        placeId: 'gym',
        exercises: [{
          exerciseId: 'bench',
          kind: 'STRENGTH',
          bodyweight: false,
          targetSets: 1,
          targetReps: 5,
          sets: [{ setType: 'WORKING', completed, reps, weightKg, perSide: true }],
        }],
      })
    const s1 = sessionWithWeight('s1', '2026-09-21', 20)
    const s2 = sessionWithWeight('s2', '2026-09-22', 22)
    const s3 = sessionWithWeight('s3', '2026-09-23', 24)
    const miss1 = sessionWithWeight('m1', '2026-09-24', 24, false, 4)
    const miss2 = sessionWithWeight('m2', '2026-09-25', 24, false, 4)
    const zeroSets = row('m3', {
      status: 'COMPLETED',
      routineId: 'r',
      performedOn: '2026-09-26',
      placeId: 'gym',
      exercises: [{
        exerciseId: 'bench',
        kind: 'STRENGTH',
        bodyweight: false,
        targetSets: 1,
        targetReps: 5,
        sets: [],
      }],
    })

    const ctx = context([zeroSets, miss2, miss1, s3, s2, s1], {
      placeId: 'gym',
      places: [placeRow],
    })

    // When: prescribe from routine
    const result = prescribe(strength(), ctx)

    // Then: streak is 3 -> triggers deload down to 20 kg using LEARNED tier (perSide: true),
    // NOT DEFAULT tier (perSide: false finds no matching sessions)
    expect(result).toMatchObject({
      weightKg: 20,
      reason: {
        code: 'DELOAD',
        source: { tier: 'LEARNED', sessions: 5 },
      },
      evidence: {
        stepSource: { tier: 'LEARNED', sessions: 5 },
      },
    })
  })
})
