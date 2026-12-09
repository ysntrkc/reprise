import { describe, expect, it } from 'vitest'
import { entryFigure, repsForSet, resizeSets, startingWeightForSet } from './perSet'

describe('per-set routine targets', () => {
  it('uses the set value when a column varies and the scalar when it does not', () => {
    const varied = { targetReps: '8', targetSetReps: ['12', '10', '8'], targetWeightKg: 50, targetSetWeightsKg: [60, null, 80] }
    expect(repsForSet(varied, 1)).toBe('10')
    expect(startingWeightForSet(varied, 1)).toBeNull()
    expect(repsForSet({ targetReps: '8' }, 1)).toBe('8')
    expect(startingWeightForSet({ targetWeightKg: 50 }, 1)).toBe(50)
  })

  it('prints a varied reps plan and keeps the existing uniform figure', () => {
    expect(entryFigure({ targetSets: 3, targetSetReps: ['12', '10', '8'] })).toBe('12 / 10 / 8')
    expect(entryFigure({ targetSets: 2, targetSetReps: ['8-10', '6-8'] })).toBe('8–10 / 6–8')
    expect(entryFigure({ targetSets: 3, targetReps: '8-12' })).toBe('3 × 8–12')
    expect(entryFigure({ targetReps: '10' })).toBe('— × 10')
    expect(entryFigure({ targetSets: 3, targetReps: '' })).toBe('3 sets')
    expect(entryFigure({ targetSets: 1, targetReps: '' })).toBe('1 set')
    expect(entryFigure({})).toBe('—')
  })

  it('cuts and extends fresh arrays while preserving a null weight tail', () => {
    const source = { targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, null] }
    const grown = resizeSets(source, 4)
    expect(grown).toMatchObject({ targetSets: 4, targetSetReps: ['12', '10', '8', '8'], targetSetWeightsKg: [60, null, null, null] })
    expect(source).toEqual({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetSetWeightsKg: [60, null, null] })
    expect(resizeSets(source, 2)).toMatchObject({ targetSets: 2, targetSetReps: ['12', '10'], targetSetWeightsKg: [60, null] })
  })

  it('normalizes equal arrays back to their scalar form', () => {
    expect(resizeSets({ targetSets: 3, targetSetReps: ['8', '8', '8'], targetSetWeightsKg: [50, 50, 50] }, 4)).toEqual({
      targetSets: 4, targetReps: '8', targetWeightKg: 50,
    })
  })
})
