import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import { prescribe, type PrescriptionContext } from './prescribe'


const row = (id: string, data: Record<string, unknown>): MirroredRow => ({
  id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data,
})
const session = (id: string, performedOn: string, logged: Record<string, unknown>, routineId = 'r') =>
  row(id, { status: 'COMPLETED', routineId, performedOn, placeId: null, exercises: [logged] })
const context = (sessions: MirroredRow[] = [], overrides: Partial<PrescriptionContext> = {}): PrescriptionContext => ({
  routineId: 'r', routineEntries: [{ exerciseId: 'bench' }], placeId: null, sessions, places: [], unit: 'kg',
  exercises: [row('bench', { name: 'Bench', equipment: 'barbell' })], ...overrides,
})

describe('prescribe double progression without base weight', () => {
  it('should_progressRepsWithoutBaseWeight_when_doubleHitWithNullWeights', () => {
    // Given: non-bodyweight 8-12 entry, latest session completed sets 10/10/9 all weightKg: null, frozen targetReps: 9, targetSets: 3
    const entry = { exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '8-12' }
    const logged = {
      exerciseId: 'bench',
      kind: 'STRENGTH',
      bodyweight: false,
      targetSets: 3,
      targetReps: 9,
      sets: [
        { setType: 'WORKING', completed: true, reps: 10, weightKg: null },
        { setType: 'WORKING', completed: true, reps: 10, weightKg: null },
        { setType: 'WORKING', completed: true, reps: 9, weightKg: null },
      ],
    }
    const ctx = context([session('a', '2026-09-24', logged)], { routineEntries: [entry] })

    // When
    const result = prescribe(entry, ctx)

    // Then -> { weightKg: null, reps: 10, reason: { code: 'FIRST_TIME' } }
    expect(result).toMatchObject({ weightKg: null, reps: 10, reason: { code: 'FIRST_TIME' } })
  })
})

describe('prescribe with the account unit', () => {
  const entry = { exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: '5' }
  const lastAt = (kg: number) => session('a', '2026-09-24', { exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: 5,
    sets: [5, 5, 5].map((reps) => ({ setType: 'WORKING', completed: true, reps, weightKg: kg })) })
  it('should_prescribeAWholePoundStepAndRecordTheUnit_when_aLbAccountHasNoRackOrHistory', () => {
    // Given: 135 lb last time, a lb account
    const result = prescribe(entry, context([lastAt(61.23)], { unit: 'lb' }))
    // When / Then
    expect(result).toMatchObject({ weightKg: 63.5, evidence: { stepSource: { tier: 'DEFAULT', equipment: 'barbell', unit: 'lb' } } })
  })
  it('should_keepTheKgDefault_when_theAccountIsKilograms', () => {
    // Given / When / Then
    expect(prescribe(entry, context([lastAt(100)]))).toMatchObject({ weightKg: 102.5, evidence: { stepSource: { tier: 'DEFAULT', equipment: 'barbell' } } })
  })
  it('should_followALbRackWhateverTheAccountUnit_when_theRackIsNative', () => {
    // Given: a pound rack at the place
    const gym = row('gym', { name: 'Gym', mode: 'DESCRIBED', equipment: [{ kind: 'BARBELL', mode: 'PLENTIFUL', unit: 'lb', base: 45, implementCount: 1, step: 5 }] })
    const withPlace = (unit: 'kg' | 'lb') => context([row('a', { ...lastAt(61.23).data, placeId: 'gym' })], { unit, placeId: 'gym', places: [gym] })
    // When / Then
    for (const unit of ['kg', 'lb'] as const)
      expect(prescribe(entry, withPlace(unit))).toMatchObject({ weightKg: 63.5, evidence: { stepSource: { tier: 'RACK', rung: { value: 140, unit: 'lb' } } } })
  })
})

describe('prescribe pyramid progression', () => {
  const pyramid = { exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: null, targetSetReps: ['12', '10', '8'] }
  const logged = (reps: number[] = [12, 10, 8], weights: Array<number | null> = [60, 65, 70]) => ({
    exerciseId: 'bench', kind: 'STRENGTH', bodyweight: false, targetSets: 3, targetReps: null, targetSetReps: ['12', '10', '8'],
    sets: reps.map((value, index) => ({ setType: 'WORKING', completed: true, reps: value, weightKg: weights[index] ?? null })),
  })

  it('should_stepEverySetUp_when_everyFrozenTargetWasHit', () => {
    const result = prescribe(pyramid, context([session('a', '2026-10-15', logged())], { routineEntries: [pyramid] }))

    expect(result).toMatchObject({
      rule: 'PYRAMID', weightKg: null, reps: null, setWeightsKg: [62.5, 67.5, 72.5],
      reason: { code: 'PYRAMID_UP', fromKg: [60, 65, 70], toKg: [62.5, 67.5, 72.5], reps: [12, 10, 8] },
    })
  })

  it('should_leavePerSetLoadsUnprescribed_when_theExerciseHasNoHistory', () => {
    expect(prescribe(pyramid, context([], { routineEntries: [pyramid] })))
      .toMatchObject({ rule: 'PYRAMID', weightKg: null, setWeightsKg: null, reps: null, reason: { code: 'FIRST_TIME' } })
  })

  it('should_holdAllThenDeloadAll_when_aPartialHitMissesThreeTimesAtTheSameWeights', () => {
    const miss = logged([12, 10, 6])
    const rows = ['24', '25', '26'].map((day) => session(day, `2026-09-${day}`, miss))

    expect(prescribe(pyramid, context(rows.slice(0, 1), { routineEntries: [pyramid] })))
      .toMatchObject({ setWeightsKg: [60, 65, 70], reason: { code: 'HOLD_MISS', streak: 1 } })
    expect(prescribe(pyramid, context(rows, { routineEntries: [pyramid] }))).toMatchObject({
      setWeightsKg: [57.5, 62.5, 67.5], reason: { code: 'PYRAMID_DELOAD', fromKg: [60, 65, 70], toKg: [57.5, 62.5, 67.5] },
    })
  })

  it('should_holdEverySet_when_oneCannotMove_andKeepNoBaseDistinctFromZero', () => {
    const topGym = row('gym', { name: 'Gym', mode: 'DESCRIBED', equipment: [{ kind: 'BARBELL', mode: 'RANGE', baseKg: 20, implementCount: 1, minKg: 20, maxKg: 70, stepKg: 2.5 }] })
    const atTop = prescribe(pyramid, context([session('a', '2026-09-24', logged())], { routineEntries: [pyramid], placeId: 'gym', places: [topGym] }))
    expect(atTop).toMatchObject({ setWeightsKg: [60, 65, 70], reason: { code: 'TOP_OF_RACK' } })

    const misses = ['24', '25', '26'].map((day) => session(day, `2026-09-${day}`, logged([12, 10, 6], [1, 5, 10])))
    expect(prescribe(pyramid, context(misses, { routineEntries: [pyramid] }))).toMatchObject({ setWeightsKg: [1, 5, 10], reason: { code: 'HOLD_MISS', atFloor: true } })

    expect(prescribe(pyramid, context([session('n', '2026-09-24', logged([12, 10, 8], [60, null, 70]))], { routineEntries: [pyramid] }))).toMatchObject({
      setWeightsKg: null, reason: { code: 'FIRST_TIME' },
    })
  })

  it('should_reportAHold_when_theLastSessionLoggedFewerSetsThanThePlan', () => {
    // given: two of the three planned sets were logged, so there is no full per-set base
    const short = session('s', '2026-09-24', logged([12, 10], [60, 65]))

    // when
    const result = prescribe(pyramid, context([short], { routineEntries: [pyramid] }))

    // then: a miss, not "first time"; loads come from last values set by set
    expect(result).toMatchObject({
      rule: 'PYRAMID', setWeightsKg: null,
      reason: { code: 'HOLD_MISS', cause: { type: 'SHORT_SETS', completed: 2, target: 3 } },
    })
  })

  it('should_holdUnjudgedLegacyPlanAtItsPerSetWeights_andKeepBodyweightAtNoRule', () => {
    const legacy = { ...logged(), targetSetReps: undefined }
    expect(prescribe(pyramid, context([session('a', '2026-09-24', legacy)], { routineEntries: [pyramid] }))).toMatchObject({
      setWeightsKg: [60, 65, 70], reason: { code: 'UNJUDGED' },
    })
    expect(prescribe({ ...pyramid, bodyweight: true }, context([session('b', '2026-09-24', logged([12, 10, 8], [0, 0, 0]))], { routineEntries: [pyramid] }))).toMatchObject({ rule: 'NONE' })
  })

  it('should_keepMissingBodyweightLoadsUnknown_when_onlySomeSetsHaveLoads', () => {
    const entry = { ...pyramid, bodyweight: true }
    const latest = { ...logged([12, 10, 8], [null, 5, 10]), bodyweight: true }
    expect(prescribe(entry, context([session('a', '2026-10-15', latest)], { routineEntries: [entry] })))
      .toMatchObject({ setWeightsKg: null, reason: { code: 'FIRST_TIME' } })
  })

  it('should_nameTheFrozenRepsHit_when_theRoutineWasEditedAfterTheSession', () => {
    const entry = { ...pyramid, targetSetReps: ['15', '12', '10'] }
    expect(prescribe(entry, context([session('a', '2026-10-15', logged())], { routineEntries: [entry] })).reason)
      .toMatchObject({ code: 'PYRAMID_UP', reps: [12, 10, 8] })
  })

  it('should_stopTheMissStreak_when_anOlderSetHasNoKnownLoad', () => {
    const rows = ['13', '14', '15'].map((day) => session(day, `2026-10-${day}`,
      logged([12, 10, 6], day === '14' ? [60, null, 70] : [60, 65, 70])))
    expect(prescribe(pyramid, context(rows, { routineEntries: [pyramid] })))
      .toMatchObject({ setWeightsKg: [60, 65, 70], reason: { code: 'HOLD_MISS', streak: 1 } })
  })

  it('should_resetTheMissStreak_when_anyEarlierSetChangedLoadOrHitItsPlan', () => {
    const oldest = session('a', '2026-10-13', logged([12, 10, 6]))
    const latest = session('c', '2026-10-15', logged([12, 10, 6]))
    for (const middle of [logged([12, 10, 6], [60, 66, 70]), logged()]) {
      expect(prescribe(pyramid, context([oldest, session('b', '2026-10-14', middle), latest], { routineEntries: [pyramid] })))
        .toMatchObject({ setWeightsKg: [60, 65, 70], reason: { code: 'HOLD_MISS', streak: 1 } })
    }
  })

  it('should_skipUnjudgedAtTheSameLoadsButBreakAtDifferentLoads_when_countingPyramidMisses', () => {
    const misses = ['12', '14', '15'].map((day) => session(day, `2026-10-${day}`, logged([12, 10, 6])))
    for (const weights of [[60, 65, 70], [60, 66, 70]]) {
      const unjudged = session('13', '2026-10-13', { ...logged([12, 10, 6], weights), targetSetReps: undefined })
      expect(prescribe(pyramid, context([...misses, unjudged], { routineEntries: [pyramid] })).reason)
        .toMatchObject(weights[1] === 65 ? { code: 'PYRAMID_DELOAD' } : { code: 'HOLD_MISS', streak: 2 })
    }
  })

  it('should_holdAllLoads_when_oneUpwardStepExceedsTheSessionDomain', () => {
    expect(prescribe(pyramid, context([session('a', '2026-10-15', logged([12, 10, 8], [60, 65, 9999.99]))], { routineEntries: [pyramid] })))
      .toMatchObject({ setWeightsKg: [60, 65, 9999.99], reason: { code: 'UNJUDGED' } })
  })

  it('should_deloadOneDefaultStepFromEachExactLoad_when_weightsAreOffTheDefaultGrid', () => {
    const rows = ['13', '14', '15'].map((day) => session(day, `2026-10-${day}`, logged([12, 10, 6], [60.1, 65.1, 70.1])))
    expect(prescribe(pyramid, context(rows, { routineEntries: [pyramid] })))
      .toMatchObject({ setWeightsKg: [57.6, 62.6, 67.6], reason: { code: 'PYRAMID_DELOAD' } })
  })

  it('should_deloadToThePreviousRung_when_itIsAboveNinetyPercentOfBase', () => {
    const gym = row('gym', { name: 'Gym', mode: 'DESCRIBED', equipment: [{ kind: 'BARBELL', mode: 'RANGE', baseKg: 20, implementCount: 1, minKg: 20, maxKg: 70, stepKg: 1 }] })
    const rows = ['13', '14', '15'].map((day) => session(day, `2026-10-${day}`, logged([12, 10, 6], [21, 26, 31])))
    expect(prescribe(pyramid, context(rows, { routineEntries: [pyramid], placeId: 'gym', places: [gym] })))
      .toMatchObject({ setWeightsKg: [20, 25, 30], reason: { code: 'PYRAMID_DELOAD' } })
  })
})
