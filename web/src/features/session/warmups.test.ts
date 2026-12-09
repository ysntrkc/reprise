import { describe, expect, it } from 'vitest'
import { tier, type StepInput } from '../progression/step'
import { fromDisplay, toDisplay } from '../units/units'
import { warmupRungs } from './warmups'

const input: StepInput = { baseKg: 80, bodyweight: false, perSide: false, equipment: 'barbell', unit: 'kg', place: null, exerciseId: 'bench', sessions: [] }

describe('warmupRungs', () => {
  it('should_roundDownThroughTheDefaultTier_when_noRackIsDescribed', () => {
    expect(warmupRungs(80, { barKg: 20, tier: tier(input) })).toEqual([
      { weightKg: 20, reps: 10 }, { weightKg: 30, reps: 5 }, { weightKg: 47.5, reps: 3 }, { weightKg: 62.5, reps: 2 },
    ])
  })

  it('should_storeKilogramsOnAFivePoundGrid_when_theAccountUsesPounds', () => {
    const workingKg = fromDisplay(180, 'lb')
    const result = warmupRungs(workingKg, { barKg: fromDisplay(45, 'lb'), tier: tier({ ...input, unit: 'lb', baseKg: workingKg }) })
    expect(result.map(rung => toDisplay(rung.weightKg, 'lb'))).toEqual([45, 70, 105, 140])
    expect(result[1]?.weightKg).toBe(fromDisplay(70, 'lb'))
  })

  it.each([0, 15, 20])('should_haveNoRungs_when_workingWeightIsAtOrBelowTheBar_%s', workingKg => {
    expect(warmupRungs(workingKg, { barKg: 20, tier: tier(input) })).toEqual([])
  })

  it('should_dropDuplicatesAndSkipTheBar_when_usingDumbbells', () => {
    expect(warmupRungs(5, { barKg: null, tier: tier({ ...input, equipment: 'dumbbell' }) })).toEqual([
      { weightKg: 2, reps: 5 }, { weightKg: 4, reps: 2 },
    ])
  })

  it('should_roundToReachableRackLoads_when_theRackHasGaps', () => {
    const resolved = tier({ ...input, place: { id: 'gym', name: 'Gym', rack: [{ kind: 'BARBELL', baseKg: 20, plates: [{ sizeKg: 10, count: 6 }], exclusions: [], additions: [], mode: 'COUNT', implementCount: 1, stepKg: null, minKg: null, maxKg: null }] } })
    expect(warmupRungs(80, { barKg: 20, tier: resolved })).toEqual([
      { weightKg: 20, reps: 10 }, { weightKg: 40, reps: 3 }, { weightKg: 60, reps: 2 },
    ])
  })

  it('should_quantiseRackRungsToStorableKilograms_when_theRackHasMicroplates', () => {
    const resolved = tier({ ...input, baseKg: 79.9, place: { id: 'gym', name: 'Gym', rack: [{ kind: 'BARBELL', baseKg: 20,
      plates: [{ sizeKg: 0.0625, count: 100 }], exclusions: [], additions: [], mode: 'PLENTIFUL', implementCount: 1, stepKg: 0.125, minKg: null, maxKg: null }] } })
    const result = warmupRungs(79.9, { barKg: 20, tier: resolved })
    expect(result).toEqual([
      { weightKg: 20, reps: 10 }, { weightKg: 31.88, reps: 5 }, { weightKg: 47.88, reps: 3 }, { weightKg: 63.88, reps: 2 },
    ])
    expect(result.every(rung => rung.weightKg === Number(rung.weightKg.toFixed(2)))).toBe(true)
  })
})

it('should_useTheLearnedGridAheadOfThePoundDefault_when_historyClearsTheFloor', () => {
  const sessions = [20, 22, 24].map((weightKg, i) => ({ id: `s${i}`, version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
    data: { status: 'COMPLETED', placeId: 'gym', exercises: [{ exerciseId: 'bench', bodyweight: false,
      sets: [{ setType: 'WORKING', weightKg, perSide: false }] }] } }))
  const resolved = tier({ ...input, sessions, unit: 'lb', place: { id: 'gym', name: 'Gym', rack: null } })
  expect(resolved.source.tier).toBe('LEARNED')
  expect(warmupRungs(80, { barKg: 20, tier: resolved }).map(rung => rung.weightKg)).toEqual([20, 32, 48, 64])
})

it('should_useTheRackUnitAheadOfTheAccountUnit_when_theRackIsNativePounds', () => {
  const resolved = tier({ ...input, place: { id: 'gym', name: 'Gym', rack: [{ kind: 'BARBELL', unit: 'lb', mode: 'PLENTIFUL',
    base: 45, implementCount: 1, step: 10, min: null, max: null, plates: [], additions: [], exclusions: [] }] } })
  const result = warmupRungs(fromDisplay(180, 'lb'), { barKg: fromDisplay(45, 'lb'), tier: resolved })
  expect(result.map(rung => toDisplay(rung.weightKg, 'lb'))).toEqual([45, 65, 105, 135])
})
