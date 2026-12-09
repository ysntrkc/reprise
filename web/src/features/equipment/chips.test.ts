import { describe, expect, it } from 'vitest'
import { chipsFor } from './chips'
import { ladderFor } from './ladder'
import { withExclusion } from './corrections'
import type { Observed } from './inference'
import type { LegacyRackEntry as RackEntry, NativeRackEntry } from './model'

const observed: Observed = {
  weights: [16, 18, 20, 22, 24], smallestJumpKg: 2, rangeKg: [16, 24], sessions: 6,
}
const rack = (over: Partial<RackEntry>): RackEntry => ({
  kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 1,
  stepKg: 2, minKg: 16, maxKg: 20, plates: [], additions: [], exclusions: [], ...over,
})

describe('chipsFor', () => {
  it('should_renderScreenSixExactly_when_thePlaceIsInferred', () => {
    // given: screen 06 — solid 16 18 20 22 24, current 22, one dashed 26
    const chips = chipsFor({ observed, rack: null, currentKg: 22, excludedToday: [] })

    // then
    expect(chips).toEqual([
      { weightKg: 16, state: 'USED' }, { weightKg: 18, state: 'USED' },
      { weightKg: 20, state: 'USED' }, { weightKg: 22, state: 'CURRENT' },
      { weightKg: 24, state: 'USED' }, { weightKg: 26, state: 'NEXT' },
    ])
  })

  it('should_offerNothing_when_thereIsNotEnoughHistory', () => {
    // given: no observed history at all
    // then
    expect(chipsFor({ observed: null, rack: null, currentKg: 22, excludedToday: [] })).toEqual([])
  })

  it('should_boundTheOfferToTheRack_when_thePlaceIsDescribed', () => {
    // given: rule 1 — the rack says what is loadable. 22 and 24 are not on this rack.
    const chips = chipsFor({ observed, rack: rack({}), currentKg: 18, excludedToday: [] })

    // then
    expect(chips.map((chip) => chip.weightKg)).toEqual([16, 18, 20])
  })

  it('should_stillOfferAReachableWeightNeverLifted_when_theRackDescribesIt', () => {
    // given: rule 1 again, the other direction — describing a rack ADDS reach, it does not reset
    const chips = chipsFor({ observed, rack: rack({ maxKg: 30 }), currentKg: 18, excludedToday: [] })

    // then: 26, 28, 30 are loadable here but never lifted
    expect(chips.map((chip) => chip.weightKg)).toContain(30)
  })

  it('should_labelANeverLiftedRackWeightAsReachable_when_itIsOnTheLadderButNotHistory', () => {
    // given: correction (a) — a weight the rack can load but the user never lifted here must not
    // be mislabelled as USED; it is a distinct fourth state, REACHABLE
    const chips = chipsFor({ observed, rack: rack({ maxKg: 30 }), currentKg: 18, excludedToday: [] })

    // then: 30 was never lifted at this place, so it must read as REACHABLE, not USED
    expect(chips).toContainEqual({ weightKg: 30, state: 'REACHABLE' })
  })

  it('should_notSuppressATypedWeightOffTheRack_when_theUserEntersOne', () => {
    // given: rule 3 — the rack bounds what is OFFERED, never what is TYPED. This is the whole
    // reconciliation of "never validate against inventory" with screen 09 existing at all.
    const chips = chipsFor({ observed, rack: rack({}), currentKg: 47.5, excludedToday: [] })

    // then: 47.5 is on no ladder, and it is still shown as the current value
    expect(chips).toContainEqual({ weightKg: 47.5, state: 'CURRENT' })
  })

  it('should_hideAWeightMarkedMissingToday_when_thisSessionExcludedIt', () => {
    // given: 20 was on the ladder, but the user marked it missing at this place today
    const chips = chipsFor({ observed, rack: null, currentKg: 16, excludedToday: [20] })

    // then
    expect(chips.map((chip) => chip.weightKg)).not.toContain(20)
  })

  it('should_offerNoNextJump_when_onlyOneWeightWasEverUsed', () => {
    // given: a single observed weight, so there is no gap to infer a next jump from
    const thin: Observed = { weights: [20], smallestJumpKg: null, rangeKg: [20, 20], sessions: 4 }
    const chips = chipsFor({ observed: thin, rack: null, currentKg: 20, excludedToday: [] })

    // then
    expect(chips.every((chip) => chip.state !== 'NEXT')).toBe(true)
  })

  it('should_computeAnExactNextChip_when_aTenthKgHistoryWouldDriftInFloat', () => {
    // given: Finding 3 (final review round) — 0.7 + 0.1 is 0.7999999999999999 in float64. A chip's
    // label is what a tap writes straight into set.weightKg, so drift here both renders and
    // persists garbage.
    const tenthKg: Observed = {
      weights: [0.5, 0.6, 0.7], smallestJumpKg: 0.1, rangeKg: [0.5, 0.7], sessions: 4,
    }
    const chips = chipsFor({ observed: tenthKg, rack: null, currentKg: 0.7, excludedToday: [] })

    // then: exactly 0.8, never 0.7999999999999999
    expect(chips).toContainEqual({ weightKg: 0.8, state: 'NEXT' })
  })

  it('should_boundACountLadder_when_thePlaceDescribesARealisticCommercialBarbell', () => {
    // given: Finding 1 (final review round) — a COUNT rack this dense reaches 51 rungs from 20 to
    // 145 kg (base 20, one 1.25 kg size x 100 total -> 50 per end -> sums 0..62.5 in 1.25 steps),
    // and `ladderFor` correctly returns them all: COUNT is finite by construction and must never be
    // clipped there. The chip ROW must still stay a shortlist.
    const denseCount: RackEntry = {
      kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
      stepKg: null, minKg: null, maxKg: null,
      plates: [{ sizeKg: 1.25, count: 100 }], additions: [], exclusions: [],
    }
    const barbellHistory: Observed = {
      weights: [60, 70, 80], smallestJumpKg: 10, rangeKg: [60, 80], sessions: 5,
    }
    const chips = chipsFor({
      observed: barbellHistory, rack: denseCount, currentKg: 70, excludedToday: [],
    })

    // then: nowhere near the full 51-rung ladder...
    expect(chips.length).toBe(12)
    // ...history and the next jump are always present...
    expect(chips).toContainEqual({ weightKg: 60, state: 'USED' })
    expect(chips).toContainEqual({ weightKg: 70, state: 'CURRENT' })
    expect(chips).toContainEqual({ weightKg: 80, state: 'USED' })
    expect(chips).toContainEqual({ weightKg: 90, state: 'NEXT' })
    // ...and the rack's far-off rungs (the true ladder runs all the way to 145) are gone
    expect(chips.map((chip) => chip.weightKg)).not.toContain(20)
    expect(chips.map((chip) => chip.weightKg)).not.toContain(145)
  })

  it('should_boundThePlentifulCeilingToTwoStepsPastNext_when_theRackIsUnbounded', () => {
    // given: correction (b) — the ceiling is next-jump + two more steps, not next + observed range
    // (which would put the ceiling at 26 + 24 = 50 here and flood the row)
    const plentiful = rack({ mode: 'PLENTIFUL', baseKg: 20, stepKg: 2.5, minKg: null, maxKg: null })
    const chips = chipsFor({ observed, rack: plentiful, currentKg: 20, excludedToday: [] })

    // then: nextKg is 26, so the ceiling is 26 + 2*2 = 30
    expect(Math.max(...chips.map((chip) => chip.weightKg))).toBe(30)
  })

  describe('storable loads', () => {
    const decimals = (n: number): number => n.toString().split('.')[1]?.length ?? 0
    const poundRack = (sizes: number[], count = 4): RackEntry =>
      rack({
        kind: 'BARBELL', mode: 'COUNT', baseKg: 20, stepKg: null, minKg: null, maxKg: null,
        plates: sizes.map((sizeKg) => ({ sizeKg, count })),
      })
    const oneSession: Observed = { weights: [20], smallestJumpKg: 2, rangeKg: [20, 20], sessions: 3 }

    it('should_offerOnlyStorableLoads_when_theRackHoldsPoundPlates', () => {
      // Given: a COUNT-mode barbell rack whose plates were entered as pound plates in kg
      const pounds = poundRack([1.134, 2.268], 2)

      // When
      const chips = chipsFor({ observed: oneSession, rack: pounds, currentKg: null, excludedToday: [] })

      // Then
      expect(chips.length).toBeGreaterThan(1)
      for (const chip of chips) expect(decimals(chip.weightKg), String(chip.weightKg)).toBeLessThanOrEqual(2)
      expect(new Set(chips.map((c) => c.weightKg)).size).toBe(chips.length)
    })

    it('should_offerOneChipAtTheRoundedLoad_when_twoLadderLoadsCollide', () => {
      // Given: plates of 1 g and 2 g (one a side) make the ladder 20, 20.002, 20.004, 20.006
      const tiny = poundRack([0.001, 0.002], 2)

      // When
      const chips = chipsFor({ observed: oneSession, rack: tiny, currentKg: null, excludedToday: [] })
      const atTwenty = chips.filter((c) => c.weightKg === 20)

      // Then: 20, 20.002 and 20.004 are one chip, and 20 is USED so USED wins over REACHABLE
      expect(atTwenty).toEqual([{ weightKg: 20, state: 'USED' }])
      expect(chips.map((c) => c.weightKg)).toEqual([20, 20.01])
      expect(
        chipsFor({ observed: oneSession, rack: tiny, currentKg: null, excludedToday: [20] }).map((c) => c.weightKg),
      ).toEqual([20.01])
    })

    it('should_keepTheCollidedChipReachable_when_noHistoryLiftedIt', () => {
      // Given: the collided 20 was never lifted, history is at 22
      const tiny = poundRack([0.001, 0.002], 2)
      const elsewhere: Observed = { weights: [22], smallestJumpKg: 2, rangeKg: [22, 22], sessions: 3 }

      // When
      const chips = chipsFor({ observed: elsewhere, rack: tiny, currentKg: null, excludedToday: [] })

      // Then
      expect(chips.filter((c) => c.weightKg === 20)).toEqual([{ weightKg: 20, state: 'REACHABLE' }])
    })

    it('should_notOfferAnExcludedLoad_when_theExclusionIsStoredAtChipPrecision', () => {
      // Given: pound plates make the raw ladder 20, 21.134, 22.268 (two plates), and the user
      // excluded the 22.27 chip, which withExclusion stores at chip precision
      const pounds = poundRack([1.134], 4)
      const excludedRack = withExclusion([pounds], 'BARBELL', 22.27)[0] ?? pounds
      const before = chipsFor({ observed: oneSession, rack: pounds, currentKg: null, excludedToday: [] })

      // When
      const chips = chipsFor({ observed: oneSession, rack: excludedRack, currentKg: null, excludedToday: [] })

      // Then: 22.27 is gone for good, every other chip is unchanged
      expect(before.map((c) => c.weightKg)).toContain(22.27)
      expect(chips.map((c) => c.weightKg)).toEqual(before.map((c) => c.weightKg).filter((kg) => kg !== 22.27))
    })

    it('should_dropTheMergedChip_when_aRackExclusionMatchesTheRoundedLoad', () => {
      // Given: raw 20.002 and 20.004 merge into 20; the rack excludes 20
      const tiny = { ...poundRack([0.001, 0.002], 2), exclusions: [20] }

      // When
      const chips = chipsFor({ observed: oneSession, rack: tiny, currentKg: null, excludedToday: [] })

      // Then
      expect(chips.map((c) => c.weightKg)).toEqual([20.01])
    })

    it('should_offerATypedCurrentWeightUnrounded_when_itHasThreeDecimals', () => {
      // Given: a typed 20.251 (the save boundary refuses it; the chip only mirrors the input)
      // When
      const chips = chipsFor({ observed, rack: null, currentKg: 20.251, excludedToday: [] })

      // Then
      expect(chips).toContainEqual({ weightKg: 20.251, state: 'CURRENT' })
    })
  })
})

// --- sub-project 46b: native pounds ------------------------------------------------------------
describe('chipsFor, native pounds', () => {
  const lbKg = (lb: number): number => Math.round((lb / 2.20462262) * 100) / 100
  const lbRack = (over: Partial<NativeRackEntry>): NativeRackEntry => ({
    kind: 'FIXED_DUMBBELL', mode: 'RANGE', unit: 'lb', base: 0, implementCount: 1,
    step: 5, min: 10, max: 30, plates: [], additions: [], exclusions: [], ...over,
  })
  const seen: Observed = { weights: [lbKg(15)], smallestJumpKg: 2.27, rangeKg: [lbKg(15), lbKg(15)], sessions: 6 }

  it('should_offerEveryCompleteLoadAsItsStorableKg_when_theRackIsInPounds', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({}), currentKg: null, excludedToday: [] })

    expect(chips.map((c) => c.weightKg)).toEqual([10, 15, 20, 25, 30].map(lbKg))
  })

  it('should_markTheUsedLoad_after_theRoundingToHundredths', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({}), currentKg: null, excludedToday: [] })

    expect(chips.find((c) => c.weightKg === lbKg(15))?.state).toBe('USED')
  })

  it('should_letTheCurrentLoadWin_when_itIsAlsoUsed', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({}), currentKg: lbKg(15), excludedToday: [] })

    expect(chips.find((c) => c.weightKg === lbKg(15))?.state).toBe('CURRENT')
  })

  it('should_dropANativeExclusion_at_chipPrecision', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({ exclusions: [20] }), currentKg: null, excludedToday: [] })

    expect(chips.map((c) => c.weightKg)).toEqual([10, 15, 25, 30].map(lbKg))
  })

  it('should_keepAnArbitraryTypedLoad_when_itIsNotOnTheLadder', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({}), currentKg: 61.5, excludedToday: [] })

    expect(chips).toContainEqual({ weightKg: 61.5, state: 'CURRENT' })
  })

  it('should_capReachableChipsAtTwelve_when_aLbLadderIsLong', () => {
    const rack = lbRack({ min: 5, max: 200, step: 5 })

    const chips = chipsFor({ observed: seen, rack, currentKg: null, excludedToday: [] })

    expect(chips).toHaveLength(12)
    expect(chips.map((c) => c.weightKg)).toContain(lbKg(15))
  })

  it('should_neverOfferAnOutOfDomainChip_when_aLegalRackReachesPastTheSessionLimit', () => {
    // Given: a legal 30000 lb RANGE rack; 20000 lb = 9071.85 kg is storable, 25000 lb and up is not
    const rack = lbRack({ min: 20000, max: 30000, step: 5000 })
    const high: Observed = { weights: [lbKg(20000)], smallestJumpKg: 2.27, rangeKg: [lbKg(20000), lbKg(20000)], sessions: 6 }

    // When
    const chips = chipsFor({ observed: high, rack, currentKg: null, excludedToday: [] })

    // Then: the hardware ladder keeps the rung, the chip row does not
    expect(ladderFor(rack, 0)).toContain(13607.77)
    expect(chips.map((c) => c.weightKg)).toEqual([lbKg(20000)])
  })

  it('should_keepATypedOutOfDomainValueAsCurrent_when_theUserTypedIt', () => {
    const chips = chipsFor({ observed: seen, rack: lbRack({}), currentKg: 13607.77, excludedToday: [] })

    expect(chips).toContainEqual({ weightKg: 13607.77, state: 'CURRENT' })
  })

  it('should_neverOfferTheNextJump_when_itRoundsAboveTheLimit', () => {
    const top: Observed = { weights: [9999], smallestJumpKg: 1, rangeKg: [9999, 9999], sessions: 6 }

    const chips = chipsFor({ observed: top, rack: null, currentKg: null, excludedToday: [] })

    expect(chips.map((c) => c.weightKg)).toEqual([9999])
  })
})
