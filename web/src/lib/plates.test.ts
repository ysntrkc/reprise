import { describe, expect, it } from 'vitest'
import { DEFAULT_PLATES, platesPerSide, unlimited } from './plates'

describe('unlimited', () => {
  it('should_haveInfiniteCounts_when_everySizeIsAvailableInAnyQuantity', () => {
    // given / when
    const plates = unlimited(DEFAULT_PLATES)

    // then: a finite stand-in would print as a real count
    expect(plates.every((plate) => plate.count === Infinity)).toBe(true)
  })
})

describe('platesPerSide', () => {
  it('should_loadHeaviestFirst_when_theTargetIsMakeable', () => {
    // given / when: 100 kg on a 20 kg bar is 40 kg a side
    const result = platesPerSide(100, 20, unlimited(DEFAULT_PLATES))

    // then
    expect(result.perSide).toEqual([25, 15])
    expect(result.remainderKg).toBe(0)
  })

  it('should_reportWhatCannotBeMade_when_theTargetIsNotReachable', () => {
    // given / when: 61 kg wants 20.5 kg a side and the smallest plate is 1.25
    const result = platesPerSide(61, 20, unlimited(DEFAULT_PLATES))

    // then: the shortfall is shown, never rounded away. Silently answering "60" would have the
    // user load something other than what the screen says.
    expect(result.perSide).toEqual([20])
    expect(result.remainderKg).toBe(1)
  })

  it('should_askForNoPlates_when_theTargetIsTheBarItself', () => {
    // given / when
    const result = platesPerSide(20, 20, unlimited(DEFAULT_PLATES))

    // then
    expect(result.perSide).toEqual([])
    expect(result.remainderKg).toBe(0)
  })

  it('should_reportANegativeRemainder_when_theBarAlreadyExceedsTheTarget', () => {
    // given / when: a 15 kg target on a 20 kg bar
    const result = platesPerSide(15, 20, unlimited(DEFAULT_PLATES))

    // then: the bar cannot be unloaded, and saying "0 remaining" would imply the target was met
    expect(result.perSide).toEqual([])
    expect(result.remainderKg).toBe(-5)
  })

  it('should_repeatADenomination_when_theLoadNeedsSeveralOfIt', () => {
    // given / when: 140 kg is 60 kg a side
    const result = platesPerSide(140, 20, unlimited(DEFAULT_PLATES))

    // then
    expect(result.perSide).toEqual([25, 25, 10])
    expect(result.remainderKg).toBe(0)
  })

  it('should_notDriftOnHalfPlates_when_theLoadIsFractional', () => {
    // given / when: 2.5 and 1.25 kg plates are where binary floating point bites
    const result = platesPerSide(72.5, 20, unlimited(DEFAULT_PLATES))

    // then: 26.25 a side = 25 + 1.25, exactly, not 1.2499999999999998 left over
    expect(result.perSide).toEqual([25, 1.25])
    expect(result.remainderKg).toBe(0)
  })

  it('should_countTheOddGramAsUnmade_when_theLoadDoesNotSplitEvenly', () => {
    // given / when: 41.101 kg of load over two sides cannot split evenly at gram resolution
    const result = platesPerSide(61.101, 20, unlimited(DEFAULT_PLATES))

    // then: 20 kg a side is genuinely on the bar, so 1.101 kg is unmade — not 1.1. The half-gram
    // the split discards is part of what could not be loaded, and must not be absorbed into a
    // number that says otherwise.
    expect(result.perSide).toEqual([20])
    expect(result.remainderKg).toBe(1.101)
  })

  it('should_stopAtTheCountTheGymOwns_when_thePlatesRunOut', () => {
    // given: 140 kg on a 20 kg bar wants six 20s per side; this rack has two.
    const result = platesPerSide(140, 20, [{ sizeKg: 20, count: 2 }, { sizeKg: 10, count: 1 }])

    // then: what it can actually load, and an HONEST remainder for the rest. 60 kg a side is
    // wanted; 2×20 + 1×10 reaches 50, so 10 kg a side is unmade — 20 kg total, the same
    // target-minus-achieved formula every other case in this file uses.
    expect(result.perSide).toEqual([20, 20, 10])
    expect(result.remainderKg).toBe(20)
  })

  it('should_behaveAsBefore_when_everyCountIsEffectivelyUnlimited', () => {
    // given: the Plentiful branch — this is the existing behaviour, now expressed as large counts
    const result = platesPerSide(82.5, 20, DEFAULT_PLATES.map((sizeKg) => ({ sizeKg, count: 99 })))

    // then
    expect(result.perSide).toEqual([25, 5, 1.25])
    expect(result.remainderKg).toBe(0)
  })

  describe('storable rounding', () => {
    const quarterPounds = unlimited([0.567])

    it('should_recoverThePlate_when_theLoadWasRoundedDown', () => {
      // Given: 20 + 2 x 0.567 = 21.134, stored as 21.13 (565 g a side, under the 567 g plate)
      // When
      const result = platesPerSide(21.13, 20, quarterPounds)

      // Then
      expect(result).toEqual({ perSide: [0.567], remainderKg: 0 })
    })

    it('should_recoverBothPlates_when_twoRoundedPlatesAreLoaded', () => {
      // Given: 20 + 4 x 0.567 = 22.268, stored as 22.27 (22.26 is not a storable rendering of it;
      // it only arose from compounded rounding, which the calculator no longer does)
      // When / Then
      expect(platesPerSide(22.27, 20, quarterPounds)).toEqual({ perSide: [0.567, 0.567], remainderKg: 0 })
    })

    it('should_notChangeAnExactMetricLoad_when_noRoundingIsInvolved', () => {
      // Given / When
      const result = platesPerSide(60, 20, unlimited([20, 10, 5, 2.5, 1.25]))

      // Then
      expect(result).toEqual({ perSide: [20], remainderKg: 0 })
    })

    it('should_stillReportTheShortfall_when_aMetricTargetIsUnreachable', () => {
      // Given / When: 21 kg wants 500 g a side and the only plate is 1.25
      const result = platesPerSide(21, 20, unlimited([1.25]))

      // Then
      expect(result).toEqual({ perSide: [], remainderKg: 1 })
    })
  })

  describe('limited inventory', () => {
    const limited = [{ sizeKg: 15, count: 1 }, { sizeKg: 10, count: 2 }]

    it('should_makeTheLoadExactly_when_greedyWouldStrandTheRemainder', () => {
      // Given: 60 kg on a 20 kg bar is 20 kg a side; greedy takes the 15 and strands 5
      // When
      const result = platesPerSide(60, 20, limited)

      // Then
      expect(result).toEqual({ perSide: [10, 10], remainderKg: 0 })
    })

    it('should_loadTheGreatestAchievableBelowTheTarget_when_noCombinationIsExact', () => {
      // Given: 22.5 kg a side; reachable per-side totals are 0, 10, 15, 20, 25, 35
      // When
      const result = platesPerSide(65, 20, limited)

      // Then: 20 a side is the most that fits, and the 5 kg shortfall is reported
      expect(result).toEqual({ perSide: [10, 10], remainderKg: 5 })
    })

    it('should_loadAPoundBarInPounds_when_givenNativeNumbers', () => {
      // Given: the search is unit-free, so a pound rack passes pounds — 145 lb on a 45 lb bar with
      // one 35 and two 25s a side, where greedy would take the 35 and strand 15 lb
      // When
      const result = platesPerSide(145, 45, [{ sizeKg: 35, count: 1 }, { sizeKg: 25, count: 2 }])

      // Then
      expect(result).toEqual({ perSide: [25, 25], remainderKg: 0 })
    })

    it('should_reachEveryReachableTotal_when_comparedWithABruteForceEnumeration', () => {
      const inventories = [
        [{ sizeKg: 15, count: 1 }, { sizeKg: 10, count: 2 }],
        [{ sizeKg: 20, count: 3 }, { sizeKg: 20, count: 1 }, { sizeKg: 5, count: 1 }],
        [{ sizeKg: 25, count: 1 }, { sizeKg: 10, count: 3 }, { sizeKg: 2.5, count: 1 }],
        [{ sizeKg: 1.25, count: 3 }, { sizeKg: 0.5, count: 2 }, { sizeKg: 5, count: 1 }],
        [{ sizeKg: 20, count: 0 }, { sizeKg: 10, count: 0 }],
        [],
      ]
      for (const inventory of inventories) {
        // Given: every per-side total, enumerated independently in grams
        let totals = new Set<number>([0])
        for (const plate of inventory) {
          const next = new Set<number>()
          for (const t of totals) {
            for (let n = 0; n <= plate.count; n++) next.add(t + n * Math.round(plate.sizeKg * 1000))
          }
          totals = next
        }
        for (const total of totals) {
          // When
          const target = (20000 + 2 * total) / 1000
          const result = platesPerSide(target, 20, inventory)

          // Then
          const used = new Map<number, number>()
          for (const size of result.perSide) used.set(size, (used.get(size) ?? 0) + 1)
          const sum = result.perSide.reduce((acc, size) => acc + Math.round(size * 1000), 0)
          expect(result.remainderKg).toBe(0)
          expect(sum).toBe(total)
          for (const [size, n] of used) {
            const owned = inventory.filter((p) => p.sizeKg === size).reduce((acc, p) => acc + p.count, 0)
            expect(n).toBeLessThanOrEqual(owned)
          }
        }
      }
    })

    it('should_notInventReachableSums_when_anUnlimitedSmallestPlateIsNotTheCommonDivisor', () => {
      // Given: unlimited 2.5 and 1 kg plates search in 500 g units; 500 g a side is unreachable.
      // An unlimited count must not overflow the distance array and read every sum as reachable.
      const result = platesPerSide(21, 20, unlimited([2.5, 1]))

      // Then
      expect(result).toEqual({ perSide: [], remainderKg: 1 })
    })

    it('should_notIterateHugeCounts_when_theInventoryIsUnlimitedAndTheTargetLarge', () => {
      // Given / When
      const result = platesPerSide(1000, 20, unlimited(DEFAULT_PLATES))

      // Then
      expect(result.remainderKg).toBe(0)
      expect(result.perSide.slice(0, 2)).toEqual([25, 25])
    })
  })
})
