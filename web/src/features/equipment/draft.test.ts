import { describe, expect, it } from 'vitest'
import { newEntryFor, validateEntry } from './draft'
import type { NativeRackEntry } from './model'
import { parseRack } from './model'

const lbBar = () => newEntryFor('BARBELL', 'lb') as NativeRackEntry

describe('newEntryFor', () => {
  it('should_presetAFortyFiveLbBarAndSixPlatesAtZero_when_aPoundBarbellIsAdded', () => {
    expect(lbBar()).toMatchObject({ unit: 'lb', mode: 'COUNT', base: 45, implementCount: 1 })
    expect(lbBar().plates).toEqual([45, 35, 25, 10, 5, 2.5].map((size) => ({ size, count: 0 })))
  })

  it('should_stepFiveLbWithNoRange_when_aPoundFixedDumbbellIsAdded', () => {
    expect(newEntryFor('FIXED_DUMBBELL', 'lb')).toMatchObject({ unit: 'lb', mode: 'RANGE', step: 5, min: null, max: null })
  })

  it('should_presetNoHandleWeight_when_aPoundLoadableDumbbellIsAdded', () => {
    const entry = newEntryFor('LOADABLE_DUMBBELL', 'lb') as NativeRackEntry
    expect(entry).toMatchObject({ unit: 'lb', mode: 'COUNT', base: 0, plates: [] })
    expect(validateEntry(entry).base).toBeTruthy()
  })

  it('should_keepKilogramsInTheLegacyWireForm_when_aKilogramEntryIsAdded', () => {
    const entry = newEntryFor('BARBELL', 'kg')
    expect(entry).toMatchObject({ kind: 'BARBELL', baseKg: 0, implementCount: 1 })
    expect(entry).not.toHaveProperty('unit')
  })

  it('should_beReadableByTheModel_when_aPresetHasNoErrors', () => {
    expect(validateEntry(lbBar())).toEqual({})
    expect(parseRack([lbBar()])).toHaveLength(1)
  })
})

describe('validateEntry', () => {
  it('should_refuseFinerThanTenthOfAPound_when_aLoadIsOffTheGrid', () => {
    expect(validateEntry({ ...lbBar(), mode: 'RANGE', step: 1.23 }).step).toBe('Pound loads go in 0.1 lb steps.')
    expect(validateEntry({ ...lbBar(), base: 45.25 }).base).toBe('Pound loads go in 0.1 lb steps.')
    expect(validateEntry({ ...lbBar(), min: 0.05 }).min).toBeTruthy()
    expect(validateEntry({ ...lbBar(), max: 99.99 }).max).toBeTruthy()
  })

  it('should_refuseFinerThanTwentiethOfAPound_when_aPlateSizeIsOffTheGrid', () => {
    expect(validateEntry({ ...lbBar(), plates: [{ size: 1.23, count: 0 }] }).plates).toBe('Pound plate sizes go in 0.05 lb steps.')
    expect(validateEntry({ ...lbBar(), plates: [{ size: 1.25, count: 0 }, { size: 0.05, count: 0 }] })).toEqual({})
  })

  it('should_refuseMoreThanTwelveSizes_when_thereAreThirteen', () => {
    const plates = Array.from({ length: 13 }, (_, i) => ({ size: i + 1, count: 0 }))
    expect(validateEntry({ ...lbBar(), plates }).plates).toBe('At most 12 plate sizes.')
  })

  it('should_refuseCountsOutsideZeroToOneHundred', () => {
    expect(validateEntry({ ...lbBar(), plates: [{ size: 5, count: 101 }] }).plates).toBe('Counts go from 0 to 100.')
    expect(validateEntry({ ...lbBar(), plates: [{ size: 5, count: -1 }] }).plates).toBe('Counts go from 0 to 100.')
    expect(validateEntry({ ...lbBar(), plates: [{ size: 5, count: 1.5 }] }).plates).toBe('Counts go from 0 to 100.')
  })

  it('should_acceptTheMaximumAndRefuseAboveIt_when_aNativeNumberIsHuge', () => {
    const kg = { ...lbBar(), unit: 'kg' as const }
    expect(validateEntry({ ...kg, base: 100000, plates: [{ size: 100000, count: 0 }] })).toEqual({})
    expect(validateEntry({ ...kg, base: 100000.1 }).base).toBe('Use 100000 or less.')
    expect(validateEntry({ ...kg, plates: [{ size: 100000.1, count: 0 }] }).plates).toBe('Use 100000 or less.')
  })

  it('should_refuseNonPositiveSteps_and_duplicatePlateSizes', () => {
    expect(validateEntry({ ...lbBar(), step: 0 }).step).toBe('Use more than 0.')
    expect(validateEntry({ ...lbBar(), max: 0 }).max).toBe('Use more than 0.')
    expect(validateEntry({ ...lbBar(), min: -5 }).min).toBe('Use 0 or more.')
    expect(validateEntry({ ...lbBar(), base: -1 }).base).toBe('Use 0 or more.')
    expect(validateEntry({ ...lbBar(), plates: [{ size: 5, count: 0 }, { size: 5, count: 1 }] }).plates).toBe('Each plate size once.')
    expect(validateEntry({ ...lbBar(), plates: [{ size: 0, count: 0 }] }).plates).toBe('Use more than 0.')
  })

  it('should_notJudgeLegacyEntries', () => {
    expect(validateEntry(newEntryFor('BARBELL', 'kg'))).toEqual({})
  })
})
