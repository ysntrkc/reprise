import { describe, expect, it } from 'vitest'
import type { MirroredRow } from '../../db/schema'
import type { LegacyRackEntry as RackEntry } from '../equipment/model'
import { stepDown, stepDownOne, stepUp, type StepInput } from './step'

const rack = (overrides: Partial<RackEntry> = {}): RackEntry => ({ kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20,
  implementCount: 1, stepKg: 2.5, minKg: null, maxKg: null, plates: [], additions: [], exclusions: [], ...overrides })
const place = (entries: import('../equipment/model').RackEntry[]) => ({ id: 'home', name: 'Home', rack: entries })
const input = (overrides: Partial<StepInput> = {}): StepInput => ({ baseKg: 100, bodyweight: false, perSide: false,
  equipment: 'barbell', place: null, exerciseId: 'bench', sessions: [], unit: 'kg', ...overrides })
const session = (id: string, weightKg: number, extras: Record<string, unknown> = {}): MirroredRow => ({
  id, version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
  data: { status: 'COMPLETED', placeId: 'home', exercises: [{ exerciseId: 'bench', bodyweight: false,
    sets: [{ setType: 'WORKING', weightKg, perSide: false }] }], ...extras },
})

describe('stepDownOne', () => {
  it('should_subtractOneStepWithoutSnappingToZero_when_usingDefaultOrLearnedSteps', () => {
    expect(stepDownOne(input({ baseKg: 60.1 }))).toMatchObject({ kind: 'STEP', weightKg: 57.6, source: { tier: 'DEFAULT' } })
    expect(stepDownOne(input({ baseKg: 61.23, unit: 'lb' }))).toMatchObject({ kind: 'STEP', weightKg: 58.97 })
    const sessions = [session('a', 20), session('b', 22), session('c', 24)]
    expect(stepDownOne(input({ baseKg: 24, place: place([]), sessions })))
      .toMatchObject({ kind: 'STEP', weightKg: 22, source: { tier: 'LEARNED' } })
    expect(stepDownOne(input({ baseKg: 2.5 }))).toMatchObject({ kind: 'FLOOR' })
  })

  it('should_chooseThePreviousStoredRung_when_aRackHasAFloorOrNativePoundLoads', () => {
    expect(stepDownOne(input({ baseKg: 21, place: place([rack({ stepKg: 1 })]) })))
      .toMatchObject({ kind: 'STEP', weightKg: 20 })
    expect(stepDownOne(input({ baseKg: 20, place: place([rack()]) }))).toMatchObject({ kind: 'FLOOR' })
    expect(stepDownOne(input({ baseKg: 63.5, place: place([{ kind: 'BARBELL', mode: 'PLENTIFUL', unit: 'lb', base: 45,
      step: 5, implementCount: 1, min: null, max: null, plates: [], additions: [], exclusions: [] }]) })))
      .toMatchObject({ kind: 'STEP', weightKg: 61.23, source: { tier: 'RACK', rung: { value: 135, unit: 'lb' } } })
  })
})

describe('stepUp and stepDown', () => {
  it('should_advanceOneRackRung_when_aDescribedRackAppliesToPerSide', () => {
    // Given / When / Then
    expect(stepUp(input({ baseKg: 20, perSide: true, equipment: 'dumbbell', place: place([rack({ kind: 'FIXED_DUMBBELL', stepKg: 2 })]) })))
      .toEqual({ kind: 'STEP', weightKg: 22, source: { tier: 'RACK', placeName: 'Home' } })
  })
  it('should_holdAtTop_when_theDescribedRangeEnds', () => {
    // Given / When / Then
    expect(stepUp(input({ baseKg: 30, place: place([rack({ mode: 'RANGE', minKg: 20, maxKg: 30 })]) })))
      .toEqual({ kind: 'TOP_OF_RACK', placeName: 'Home' })
  })
  it('should_fallThroughToLearnedOrDefault_when_rackIsAmbiguousOrEmpty', () => {
    // Given: two dumbbell kinds are ambiguous; a rack without step has no rung
    const rows = [session('a', 20), session('b', 22), session('c', 24)]
    // When / Then
    expect(stepUp(input({ baseKg: 24, equipment: 'dumbbell', place: place([rack({ kind: 'FIXED_DUMBBELL' }), rack({ kind: 'LOADABLE_DUMBBELL' })]), sessions: rows })))
      .toEqual({ kind: 'STEP', weightKg: 26, source: { tier: 'LEARNED', sessions: 3 } })
    expect(stepUp(input({ baseKg: 20, place: place([rack({ stepKg: null })]) }))).toMatchObject({ kind: 'STEP', source: { tier: 'DEFAULT' } })
  })
  it('should_filterDraftDropAndOtherPerSide_when_learningAJump', () => {
    // Given: three valid sessions plus poison values that would make the jump 0.1
    const rows = [session('a', 20), session('b', 22), session('c', 24),
      session('d', 24.1, { status: 'DRAFT' }),
      session('e', 24.1, { exercises: [{ exerciseId: 'bench', bodyweight: false, sets: [{ setType: 'DROP', weightKg: 24.1, perSide: false }] }] }),
      session('f', 24.1, { exercises: [{ exerciseId: 'bench', bodyweight: false, sets: [{ setType: 'WORKING', weightKg: 24.1, perSide: true }] }] })]
    // When / Then
    const snapshot = structuredClone(rows)
    expect(stepUp(input({ baseKg: 24, place: place([]), sessions: rows }))).toMatchObject({ weightKg: 26, source: { tier: 'LEARNED', sessions: 3 } })
    expect(rows).toEqual(snapshot)
  })
  it('should_skipCorruptRowWithNullData_when_learningAJump', () => {
    // Given: three valid sessions plus a corrupt row with data: null
    const corrupt = { id: 'corrupt', version: 1, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: null as unknown as MirroredRow['data'] }
    const rows = [session('a', 20), corrupt, session('b', 22), session('c', 24)]
    // When / Then
    expect(stepUp(input({ baseKg: 24, place: place([]), sessions: rows }))).toMatchObject({ weightKg: 26, source: { tier: 'LEARNED', sessions: 3 } })
  })
  it('should_skipRungWhenStorageRoundingErasesStep_when_steppingUpOnRack', () => {
    // Given: a rack with base 20 and rungs 20.001, 22
    const rackEntry = rack({ baseKg: 20, stepKg: null, additions: [20.001, 22] })
    // When / Then: stepUp from 20 gives 22, not 20
    expect(stepUp(input({ baseKg: 20, place: place([rackEntry]) }))).toEqual({
      kind: 'STEP',
      weightKg: 22,
      source: { tier: 'RACK', placeName: 'Home' },
    })
  })
  it('should_fallToDefaultTier_when_learnedJumpRoundsToUnderTenGrams', () => {
    // Given: observed weights 20.000/20.004/20.008 over three sessions (4 g jump)
    const rows = [session('a', 20), session('b', 20.004), session('c', 20.008)]
    // When / Then: source tier DEFAULT
    expect(stepUp(input({ baseKg: 20, place: place([]), sessions: rows }))).toMatchObject({
      source: { tier: 'DEFAULT' },
    })
  })
  it('should_fallToDefaultTier_when_learnedJumpIsUnderTenGrams', () => {
    // Given: observed weights 20.000/20.007/20.014 over three sessions (7 g jump)
    const rows = [session('a', 20), session('b', 20.007), session('c', 20.014)]
    // When / Then: source tier DEFAULT
    expect(stepUp(input({ baseKg: 20, place: place([]), sessions: rows }))).toMatchObject({
      source: { tier: 'DEFAULT' },
    })
  })
  it('should_fallToDefaultTier_when_learnedJumpExceedsTwiceDefaultJump', () => {
    // Given: barbell, place with no rack, completed sessions at 60, 60, 60 and 80 kg
    const gapRows = [session('a', 60), session('b', 60), session('c', 60), session('d', 80)]
    // When / Then: one-off gap (60 -> 80 kg) falls through to DEFAULT tier
    expect(stepUp(input({ baseKg: 60, place: place([]), sessions: gapRows }))).toMatchObject({
      kind: 'STEP',
      weightKg: 62.5,
      source: { tier: 'DEFAULT' },
    })

    // And: a learned 5 kg jump on barbell (sessions 60, 65, 70) is still LEARNED with 65 from 60
    const learnedRows = [session('a', 60), session('b', 65), session('c', 70)]
    expect(stepUp(input({ baseKg: 60, place: place([]), sessions: learnedRows }))).toMatchObject({
      kind: 'STEP',
      weightKg: 65,
      source: { tier: 'LEARNED' },
    })
  })

  it('should_useEquipmentDefaultsWithoutPlace_when_noPlaceIsAssigned', () => {
    // Given / When / Then: review focus 3, no tiers 1–2
    for (const [equipment, jump] of [['barbell', 2.5], ['e-z curl bar', 2.5], ['dumbbell', 2], ['kettlebells', 4], ['cable', 5], ['machine', 5], ['body only', 2.5]] as const)
      expect(stepUp(input({ baseKg: 20.1, equipment, sessions: [session('a', 20), session('b', 22), session('c', 24)] }))).toMatchObject({ weightKg: 20.1 + jump, source: { tier: 'DEFAULT' } })
  })
  it('should_roundToHundredthAndDeloadToHighestLoadableRung_when_arithmeticNeedsIt', () => {
    // Given / When / Then
    expect(stepUp(input({ baseKg: 20.1 }))).toMatchObject({ weightKg: 22.6 })
    expect(stepUp(input({ baseKg: 20.001, place: place([rack({ baseKg: 20.001, stepKg: 0.014 })]) }))).toMatchObject({ weightKg: 20.02 })
    expect(stepDown(input({ baseKg: 100, place: place([rack()]) }))).toMatchObject({ weightKg: 90, source: { tier: 'RACK' } })
  })
  it('should_reduceAtLeastOneStepOrReportFloor_when_deloading', () => {
    // Given / When / Then
    expect(stepDown(input({ baseKg: 1 }))).toMatchObject({ kind: 'FLOOR' })
    expect(stepDown(input({ baseKg: 100 }))).toMatchObject({ kind: 'STEP', weightKg: 90 })
    expect(stepDown(input({ baseKg: 20, place: place([rack({ mode: 'RANGE', minKg: 20, maxKg: 40 })]) }))).toMatchObject({ kind: 'FLOOR' })
  })
  it('should_skipRackAndLearning_when_bodyweightHasAddedLoad', () => {
    // Given / When / Then
    expect(stepUp(input({ baseKg: 20, bodyweight: true, place: place([rack()]) }))).toMatchObject({ source: { tier: 'DEFAULT' } })
  })
})

type NativeEntry = import('../equipment/model').NativeRackEntry
const lbRack = (overrides: Partial<NativeEntry> = {}): NativeEntry => ({ kind: 'BARBELL', mode: 'PLENTIFUL', unit: 'lb', base: 45,
  implementCount: 1, step: 5, min: null, max: null, plates: [], additions: [], exclusions: [], ...overrides })
const LB135 = 61.23
const LB140 = 63.5
const LB145 = 65.77

describe('native-unit racks', () => {
  it('should_followLbRackRungs_when_theAccountIsKilograms', () => {
    // Given: a pound rack, a kilogram account, last load 135 lb stored as 61.23 kg
    const rackPlace = place([lbRack()])
    // When / Then: the next physical rung is 140 lb, then 145 lb, each converted once from the whole load
    expect(stepUp(input({ baseKg: LB135, place: rackPlace })))
      .toEqual({ kind: 'STEP', weightKg: LB140, source: { tier: 'RACK', placeName: 'Home', rung: { value: 140, unit: 'lb' } } })
    expect(stepUp(input({ baseKg: LB140, place: rackPlace }))).toMatchObject({ weightKg: LB145, source: { tier: 'RACK' } })
  })
  it('should_followKgRackRungs_when_theAccountIsPounds', () => {
    // Given / When / Then
    expect(stepUp(input({ baseKg: 100, unit: 'lb', place: place([rack()]) })))
      .toEqual({ kind: 'STEP', weightKg: 102.5, source: { tier: 'RACK', placeName: 'Home' } })
    expect(stepUp(input({ baseKg: 100, unit: 'lb', place: place([lbRack({ unit: 'kg', base: 20, step: 2.5 })]) })))
      .toMatchObject({ weightKg: 102.5, source: { tier: 'RACK', rung: { value: 102.5, unit: 'kg' } } })
  })
  it('should_notDrift_when_stepUpIsRepeatedOnALbRack', () => {
    // Given: 135 lb, walked up ten times by feeding each stored load back in
    let kg = LB135
    const lbs: number[] = []
    for (let i = 0; i < 10; i += 1) {
      const result = stepUp(input({ baseKg: kg, place: place([lbRack()]) }))
      if (result.kind !== 'STEP' || result.source.tier !== 'RACK') throw new Error('expected a rack step')
      kg = result.weightKg
      lbs.push(result.source.rung!.value)
    }
    // Then: exactly 140..185 lb
    expect(lbs).toEqual([140, 145, 150, 155, 160, 165, 170, 175, 180, 185])
  })
  it('should_stepToNextPhysicalLoad_when_aLbCountRackHasPlates', () => {
    // Given: 45 lb bar, per-end 45, 10, 5 (counts are totals): loads 45,55,65,75,135,145...
    const counted = lbRack({ mode: 'COUNT', plates: [{ size: 45, count: 4 }, { size: 10, count: 2 }, { size: 5, count: 2 }] })
    // When / Then
    expect(stepUp(input({ baseKg: LB135, place: place([counted]) }))).toMatchObject({ weightKg: LB145, source: { tier: 'RACK', rung: { value: 145, unit: 'lb' } } })
  })
  it('should_skipExclusionsAboveTheCurrentLoad_when_aLbRackExcludesRungs', () => {
    // Given: 140, 145 and 150 lb excluded
    const excluded = lbRack({ exclusions: [140, 145, 150] })
    // When / Then: the exclusions do not make the reachable 155 lb look like the top of the rack
    expect(stepUp(input({ baseKg: LB135, place: place([excluded]) }))).toMatchObject({ weightKg: 70.31, source: { rung: { value: 155, unit: 'lb' } } })
  })
  it('should_reportTopOfRackAndFloor_when_aLbRangeEnds', () => {
    // Given: 45-135 lb in 5 lb steps
    const range = place([lbRack({ mode: 'RANGE', min: 45, max: 135 })])
    // When / Then
    expect(stepUp(input({ baseKg: LB135, place: range }))).toEqual({ kind: 'TOP_OF_RACK', placeName: 'Home' })
    expect(stepDown(input({ baseKg: 20.41, place: range }))).toMatchObject({ kind: 'FLOOR', source: { tier: 'RACK' } })
  })
  it('should_deloadToTheHighestLbRungAtOrBelowNinetyPercent_when_aLbRackApplies', () => {
    // Given: 135 lb, 90% is 121.5 lb
    // When / Then: 120 lb on the pound grid
    expect(stepDown(input({ baseKg: LB135, place: place([lbRack()]) })))
      .toMatchObject({ kind: 'STEP', weightKg: 54.43, source: { tier: 'RACK', rung: { value: 120, unit: 'lb' } } })
  })
  it('should_skipRungWhenStorageRoundingErasesStep_when_aNativeKgRackHasCollidingAdditions', () => {
    // Given: native kg additions 20.001 and 22 on a rack stepping nowhere
    const nativeKg = { kind: 'BARBELL', mode: 'PLENTIFUL' as const, unit: 'kg' as const, base: 20, implementCount: 1, step: null,
      min: null, max: null, plates: [], additions: [20.001, 22], exclusions: [] }
    // When / Then
    expect(stepUp(input({ baseKg: 20, place: place([nativeKg]) }))).toMatchObject({ weightKg: 22, source: { tier: 'RACK' } })
  })
  it('should_offerNoRackTier_when_nativeBarbellsAreAmbiguousOrUnread', () => {
    // Given / When / Then: two lb barbells; and a barbell the client could not read
    expect(stepUp(input({ baseKg: LB135, place: place([lbRack(), lbRack({ step: 2.5 })]) }))).toMatchObject({ source: { tier: 'DEFAULT' } })
    expect(stepUp(input({ baseKg: LB135, place: { ...place([lbRack()]), unreadKinds: ['BARBELL'] } }))).toMatchObject({ source: { tier: 'DEFAULT' } })
  })
})

describe('account-unit default tier', () => {
  it('should_stepFiveLbAsAWholeLoad_when_aLbAccountHasNoRackOrHistory', () => {
    // Given: barbell, last 135 lb as 61.23 kg
    // When / Then: +5 lb on the pound grid, converted once; repeating is exact
    expect(stepUp(input({ baseKg: LB135, unit: 'lb' })))
      .toEqual({ kind: 'STEP', weightKg: LB140, source: { tier: 'DEFAULT', equipment: 'barbell', unit: 'lb' } })
    expect(stepUp(input({ baseKg: LB140, unit: 'lb' }))).toMatchObject({ weightKg: LB145 })
  })
  it('should_stepFiveLbPerHand_when_aLbAccountLiftsDumbbells', () => {
    // Given / When / Then: 50 lb (22.68 kg) -> 55 lb (24.95 kg)
    expect(stepUp(input({ baseKg: 22.68, unit: 'lb', equipment: 'dumbbell', perSide: true })))
      .toMatchObject({ weightKg: 24.95, source: { tier: 'DEFAULT', unit: 'lb' } })
  })
  it('should_keepMetricDefaults_when_theAccountIsKilogramsOrTheEquipmentHasNoPoundDefault', () => {
    // Given / When / Then
    const kg = stepUp(input({ baseKg: 20.1 }))
    expect(kg).toMatchObject({ weightKg: 22.6, source: { tier: 'DEFAULT', equipment: 'barbell' } })
    expect('unit' in (kg as { source: object }).source).toBe(false)
    for (const [equipment, jump] of [['cable', 5], ['machine', 5], ['kettlebells', 4], [null, 2.5], ['e-z curl bar', 2.5]] as const) {
      const result = stepUp(input({ baseKg: 20, unit: 'lb', equipment }))
      expect(result).toMatchObject({ weightKg: 20 + jump, source: { tier: 'DEFAULT' } })
      expect('unit' in (result as { source: object }).source).toBe(false)
    }
  })
  it('should_deloadOnThePoundGrid_when_aLbAccountHasNoRackOrHistory', () => {
    // Given: 135 lb, 90% is 121.5 lb
    // When / Then: whole 5 lb multiple below that: 120 lb
    expect(stepDown(input({ baseKg: LB135, unit: 'lb' }))).toMatchObject({ kind: 'STEP', weightKg: 54.43, source: { tier: 'DEFAULT', unit: 'lb' } })
    expect(stepDown(input({ baseKg: 2, unit: 'lb' }))).toMatchObject({ kind: 'FLOOR' })
  })
  it('should_keepLearnedHistoryKgSteps_when_theAccountIsPounds', () => {
    // Given: 20, 22, 24 kg history at the place
    const rows = [session('a', 20), session('b', 22), session('c', 24)]
    // When / Then: still +2 kg, not a pound step
    expect(stepUp(input({ baseKg: 24, unit: 'lb', place: place([]), sessions: rows })))
      .toEqual({ kind: 'STEP', weightKg: 26, source: { tier: 'LEARNED', sessions: 3 } })
  })
  it('should_judgeLearnedOutliersByTheMetricDefault_when_theAccountIsPounds', () => {
    // Given: a 5 kg learned barbell jump is within 2 x 2.5 kg; a 20 kg gap is not
    const learned = [session('a', 60), session('b', 65), session('c', 70)]
    const gap = [session('a', 60), session('b', 60), session('c', 60), session('d', 80)]
    // When / Then: the lb default (5 lb) does not shrink the threshold
    expect(stepUp(input({ baseKg: 60, unit: 'lb', place: place([]), sessions: learned }))).toMatchObject({ weightKg: 65, source: { tier: 'LEARNED' } })
    expect(stepUp(input({ baseKg: 60, unit: 'lb', place: place([]), sessions: gap }))).toMatchObject({ source: { tier: 'DEFAULT', unit: 'lb' } })
  })

  describe('session weight domain', () => {
    const lbRange = { kind: 'FIXED_DUMBBELL' as const, mode: 'RANGE' as const, unit: 'lb' as const, base: 0, implementCount: 1,
      step: 5000, min: 20000, max: 30000, plates: [], additions: [], exclusions: [] }

    it('should_holdAtTheTopRung_when_theNextRackRungIsNotStorable', () => {
      // Given: 25000 lb and 30000 lb are physical rungs but exceed numeric(6,2)
      const result = stepUp(input({ baseKg: 9071.85, equipment: 'dumbbell', place: place([lbRange]) }))

      // Then
      expect(result).toEqual({ kind: 'TOP_OF_RACK', placeName: 'Home' })
    })

    it('should_stepToTheLimit_when_theRungIsExactlyStorable', () => {
      const result = stepUp(input({ baseKg: 9999.98, place: place([rack({ mode: 'RANGE', minKg: 9999.98, maxKg: 9999.99, additions: [9999.99] })]) }))

      expect(result).toMatchObject({ kind: 'STEP', weightKg: 9999.99 })
    })

    it('should_notStep_when_aDefaultStepWouldRoundAboveTheLimit', () => {
      const result = stepUp(input({ baseKg: 9999, equipment: 'barbell' }))

      expect(result.kind).not.toBe('STEP')
    })

    it('should_notStep_when_aLearnedStepWouldPassTheLimit', () => {
      const rows = [session('a', 9996), session('b', 9998), session('c', 9999)]

      expect(stepUp(input({ baseKg: 9999, place: place([]), sessions: rows })).kind).not.toBe('STEP')
    })
  })
})
