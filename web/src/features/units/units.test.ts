import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { inSessionDomain, storableKg } from '../equipment/storable'
import { fromDisplay, fromLbHundredths, toDisplay, formatWeight, formatTonnage, formatWeightError, LB_PER_KG, type WeightUnit } from './units'

describe('weight units', () => {
  it('should_roundTripEveryTenthPound_when_withinTheStorageRange', () => {
    const bound = Math.floor(9999.99 * LB_PER_KG * 10)
    const failures: number[] = []
    for (let tenth = -bound; tenth <= bound; tenth += 1) {
      const value = tenth / 10
      if (toDisplay(fromDisplay(value, 'lb'), 'lb') !== value) failures.push(value)
    }
    expect(failures).toEqual([])
  })
  it('should_keepKilogramsAndStoreTwoDecimals_when_convertingInput', () => {
    expect(fromDisplay(135, 'lb')).toBe(61.23)
    expect(fromDisplay(82.5, 'kg')).toBe(82.5)
    expect(toDisplay(82.5, 'kg')).toBe(82.5)
    expect(toDisplay(61.23, 'lb')).toBe(135)
  })
  it('should_formatLoadsAndTonnage_when_unitsChange', () => {
    expect(formatWeight(82.5, 'kg')).toBe('82.5 kg')
    expect(formatWeight(61.23, 'lb')).toBe('135 lb')
    expect(formatWeight(12.5, 'kg', { signed: true })).toBe('+12.5 kg')
    expect(formatWeight(-12.5, 'kg', { signed: true })).toBe('-12.5 kg')
    expect(formatWeight(0, 'kg', { signed: true })).toBe('0 kg')
    expect(formatTonnage(37700, 'kg')).toBe('37.7 t')
    expect(formatTonnage(37700, 'lb')).toBe('83.1k lb')
  })
})

it('should_nameBothStorageBoundsInTheUsersUnit_when_validationFails', () => {
  expect(formatWeightError('weight must be at least -9999.99 kg', 'lb')).toBe('weight must be at least -22046.2 lb')
  expect(formatWeightError('target weight must be at most 9999.99 kg', 'lb')).toBe('target weight must be at most 22046.2 lb')
  expect(formatWeightError('weight must be at most 9999.99 kg', 'kg')).toBe('weight must be at most 9999.99 kg')
})

describe('fromLbHundredths', () => {
  it('should_convertACompleteLoadToStorableKgOnce', () => {
    expect(fromLbHundredths(13500)).toBe(61.23)
    expect(fromLbHundredths(4500)).toBe(20.41)
  })

  it('should_agreeWithFromDisplay_when_theLoadIsOnTheTenthGrid', () => {
    for (const lb of [45, 47.5, 100.1, 315.4]) expect(fromLbHundredths(Math.round(lb * 100))).toBe(fromDisplay(lb, 'lb'))
  })
})

// The Android app runs these same cases (contract/README.md): a rule changed here is changed there.
type UnitCase = { name: string; unit: WeightUnit; expected: unknown } & Record<string, unknown>
const unitsContract = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/units.json'), 'utf8')) as Record<
  string,
  UnitCase[]
>

describe('contract/units.json', () => {
  const run: Record<string, (c: UnitCase) => unknown> = {
    toDisplay: (c) => toDisplay(c.kg as number, c.unit),
    fromDisplay: (c) => fromDisplay(c.value as number, c.unit),
    roundTrip: (c) => toDisplay(fromDisplay(c.lb as number, 'lb'), 'lb'),
    fromLbHundredths: (c) => fromLbHundredths(c.hundredths as number),
    formatWeight: (c) => formatWeight(c.kg as number, c.unit, { signed: c.signed as boolean }),
    formatTonnage: (c) => formatTonnage(c.kg as number, c.unit),
    formatWeightError: (c) => formatWeightError(c.message as string, c.unit),
    storableKg: (c) => storableKg(c.kg as number),
    inSessionDomain: (c) => inSessionDomain(c.kg as number),
  }
  for (const [key, cases] of Object.entries(unitsContract)) {
    it.each(cases)(`${key}: $name`, (c) => {
      // Given / When / Then: -0 and 0 are the same load
      expect(run[key]!(c) === 0 ? 0 : run[key]!(c)).toEqual(c.expected)
    })
  }
})
