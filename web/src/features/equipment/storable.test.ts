import { describe, expect, it } from 'vitest'
import { inSessionDomain, storableKg } from './storable'

const decimals = (n: number): number => n.toString().split('.')[1]?.length ?? 0

describe('storableKg', () => {
  it.each([
    [20.004, 20],
    [20.005, 20.01],
    [21.134, 21.13],
    [-20.251, -20.25],
    [0.1 + 0.2, 0.3],
  ])('should_roundToTheNearestHundredth_when_givenAKg(%s)', (given, expected) => {
    // Given: a kg value, possibly with float drift or more than two decimals
    // When
    const result = storableKg(given)

    // Then
    expect(result).toBe(expected)
    expect(decimals(result)).toBeLessThanOrEqual(2)
  })
})

describe('inSessionDomain', () => {
  it.each([
    [9999.99, true],
    [9999.994, true], // rounds to 9999.99
    [9999.996, false], // the first value that rounds above the limit
    [-9999.99, true],
    [-9999.996, false],
    [13607.77, false], // 30000 lb
  ])('should_judgeTheStoredValue_when_%s', (kg, expected) => {
    expect(inSessionDomain(kg)).toBe(expected)
  })
})
