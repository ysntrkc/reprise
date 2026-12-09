import { describe, expect, it } from 'vitest'
import { formatIn, kgToUnit, ladderFor, perEndInventory, perEndPlates, rackFigure, subsFor, valueOfSub } from './ladder'
import { parseRack, type LegacyRackEntry as RackEntry, type NativeRackEntry } from './model'

const entry = (over: Partial<RackEntry>): RackEntry => ({
  kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
  stepKg: null, minKg: null, maxKg: null, plates: [], additions: [], exclusions: [], ...over,
})

describe('ladderFor, COUNT mode', () => {
  it('should_reachFiveWeightsInTwoKgSteps_when_givenTheHandoffsWorkedExample', () => {
    // given: screen 09 verbatim — 2 kg handles x2, and 4 x 2 kg + 8 x 1 kg TOTAL, both handles
    const rack = entry({ plates: [{ sizeKg: 2, count: 4 }, { sizeKg: 1, count: 8 }] })

    // when
    const ladder = ladderFor(rack, 100)

    // then: "2 -> 10 kg a hand in 2 kg steps. Plates load both ends, so a 1 kg jump is never
    // symmetrical." Five weights, not nine, and 2 kg steps, not 1 kg.
    expect(ladder).toEqual([2, 4, 6, 8, 10])
  })

  it('should_notReachNineWeights_when_theInventoryIsMistakenForPerHandle', () => {
    // given: the same rack. Treating the counts as per-handle gives per-end {2kg x2, 1kg x4},
    // sums 0..8, and totals 2,4,...,18 — nine weights. This test names that specific bug, because
    // an assertion that only confirms the right answer would pass on a fixture change.
    const ladder = ladderFor(entry({ plates: [{ sizeKg: 2, count: 4 }, { sizeKg: 1, count: 8 }] }), 100)

    // then
    expect(ladder).toHaveLength(5)
    expect(ladder).not.toContain(18)
  })

  it('should_neverProduceAnAsymmetricJump_when_theSmallestPlateIsOneKg', () => {
    // given: the second plausible bug — ignoring symmetry and stepping by the plate itself
    const ladder = ladderFor(entry({ plates: [{ sizeKg: 1, count: 8 }] }), 100)

    // then: every gap is twice the smallest plate
    const gaps = ladder.slice(1).map((w, i) => w - ladder[i]!)
    expect(new Set(gaps)).toEqual(new Set([2]))
  })

  it('should_divideTheInventoryInTwo_when_theImplementIsASingleBarbell', () => {
    // given: implementCount 1 — a bar loads two ends and there is only one bar
    const rack = entry({ kind: 'BARBELL', baseKg: 20, implementCount: 1,
                         plates: [{ sizeKg: 20, count: 2 }] })

    // then: one 20 per end -> 20, 60. Not 20, 60, 100.
    expect(ladderFor(rack, 200)).toEqual([20, 60])
  })

  it('should_returnJustTheBase_when_thereAreNoPlates', () => {
    expect(ladderFor(entry({ plates: [] }), 100)).toEqual([2])
  })

  it('should_stayExact_when_thePlatesAreQuarterKilos', () => {
    // given: 1.25 kg is where floating point starts leaving 1.2499999999999998 behind
    const rack = entry({ kind: 'BARBELL', baseKg: 20, implementCount: 1,
                         plates: [{ sizeKg: 1.25, count: 2 }] })

    // then
    expect(ladderFor(rack, 100)).toEqual([20, 22.5])
  })

  it('should_dropTheEntry_when_aPlateCountIsPathologicallyLarge', () => {
    // given: a fat-fingered stepper value. The bound against this lives at the parse boundary
    // (model.ts's plateSchema caps a plate's count at 100), not in ladder.ts's arithmetic — so this
    // exercises the real boundary via `parseRack` rather than constructing a RackEntry by hand.
    const parsed = parseRack([
      { kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
        plates: [{ sizeKg: 1, count: 99999 }] },
    ])

    // then: the entry is dropped before it ever reaches ladderFor — there is nothing to compute
    expect(parsed).toHaveLength(0)
  })

  it('should_stillReachTheTrueMaximum_when_theCeilingIsLowerThanIt', () => {
    // given: the worked example again, whose true COUNT maximum is 10 kg
    const rack = entry({ plates: [{ sizeKg: 2, count: 4 }, { sizeKg: 1, count: 8 }] })

    // when: a ceiling well below that true maximum
    const ladder = ladderFor(rack, 5)

    // then: COUNT is finite by construction and must not be clipped by the ceiling — a
    // history-derived ceiling (Task 9's chips.ts) must never truncate a rack-reachable weight
    expect(ladder).toEqual([2, 4, 6, 8, 10])
  })
})

describe('ladderFor, entries that describe nothing usable yet', () => {
  // Finding 2 (final review round): a rack entry saved before it is filled in must yield NO rungs,
  // and no ladder may ever contain a non-positive weight — the editor's own copy ("Reprise just
  // assumes a full rack") is a promise that "no opinion" means silence, not a spurious 0 kg chip.

  it('should_reachNothing_when_theEntryIsTheFreshUntouchedPlentifulDefault', () => {
    // given: exactly what RackEditorPage's "Add equipment" control creates
    const fresh = entry({ kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 0, implementCount: 1,
                          stepKg: null, plates: [] })

    // then: no step means no opinion on what lies above the handle — not a rung at 0
    expect(ladderFor(fresh, 200)).toEqual([])
  })

  it('should_reachNothing_when_aRangeEntryHasOnlyAMinimum', () => {
    const minOnly = entry({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 4, implementCount: 2,
                            minKg: 4, maxKg: null, stepKg: null })
    expect(ladderFor(minOnly, 100)).toEqual([])
  })

  it('should_reachNothing_when_aRangeEntryHasNoMinimum', () => {
    // given: a max and a step but no minimum. This is the one degenerate RANGE shape the explicit
    // gate in `ladderFor` actually decides — the others are already caught by `steppedLadder`'s own
    // `stepGrams <= 0` guard, so removing the gate would not change them. Here it does: falling back
    // to `minKg ?? baseKg` with a zero base would walk 0, 10, 20 … 50 and offer five weights the
    // rack never described.
    const noMin = entry({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0, implementCount: 2,
                          minKg: null, maxKg: 50, stepKg: 10 })
    expect(ladderFor(noMin, 100)).toEqual([])
  })

  it('should_reachNothing_when_aRangeEntryHasNoStep', () => {
    // given: min and max are both real numbers, but without a step nothing between them is known
    const noStep = entry({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 4, implementCount: 2,
                           minKg: 4, maxKg: 40, stepKg: null })
    expect(ladderFor(noStep, 100)).toEqual([])
  })

  it('should_reachNothing_when_aCountEntryHasNoPlatesAndAZeroBase', () => {
    // given: the fresh entry above, switched to COUNT before any plate size is added
    const noPlatesZeroBase = entry({ kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 0,
                                     implementCount: 2, plates: [] })
    expect(ladderFor(noPlatesZeroBase, 100)).toEqual([])
  })

  it('should_stillReachTheBase_when_aCountEntryHasNoPlatesButARealHandleWeight', () => {
    // regression: a nonzero handle is a real, liftable weight even with no plates loaded yet
    expect(ladderFor(entry({ plates: [] }), 100)).toEqual([2])
  })
})

describe('ladderFor, other modes', () => {
  it('should_stepFromTheBaseToTheCeiling_when_theModeIsPlentiful', () => {
    const rack = entry({ kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20,
                         implementCount: 1, stepKg: 2.5 })
    expect(ladderFor(rack, 30)).toEqual([20, 22.5, 25, 27.5, 30])
  })

  it('should_enumerateTheRack_when_theModeIsRange', () => {
    const rack = entry({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0,
                         implementCount: 1, minKg: 5, maxKg: 15, stepKg: 2.5 })
    expect(ladderFor(rack, 100)).toEqual([5, 7.5, 10, 12.5, 15])
  })
})

describe('ladderFor, additions and exclusions', () => {
  it('should_includeAStray_when_oneIsRecorded', () => {
    // given: "a 35 in a 2 kg ladder"
    const rack = entry({ mode: 'RANGE', baseKg: 0, minKg: 2, maxKg: 6, stepKg: 2, additions: [35] })
    expect(ladderFor(rack, 100)).toEqual([2, 4, 6, 35])
  })

  it('should_removeAGap_when_aWeightIsMarkedNeverHere', () => {
    const rack = entry({ mode: 'RANGE', baseKg: 0, minKg: 2, maxKg: 6, stepKg: 2, exclusions: [4] })
    expect(ladderFor(rack, 100)).toEqual([2, 6])
  })
})

describe('perEndInventory', () => {
  it('should_divideByImplementCountAndTwo_when_givenTheHandoffsWorkedExample', () => {
    // given: screen 09 verbatim
    const rack = entry({ plates: [{ sizeKg: 2, count: 4 }, { sizeKg: 1, count: 8 }] })

    // when
    const perEnd = perEndInventory(rack)

    // then: 4/(2*2)=1 x 2kg, 8/(2*2)=2 x 1kg
    expect(perEnd).toEqual([{ sizeKg: 2, count: 1 }, { sizeKg: 1, count: 2 }])
  })
})

// --- sub-project 46b: native-unit entries --------------------------------------------------------
const lbKg = (lb: number): number => Math.round((lb / 2.20462262) * 100) / 100

const lbEntry = (over: Partial<NativeRackEntry>): NativeRackEntry => ({
  kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
  step: null, min: null, max: null, plates: [], additions: [], exclusions: [], ...over,
})

describe('ladderFor, native pounds', () => {
  it('should_storeSixtyOnePointTwoThreeKg_when_aFortyFiveLbBarCarriesTwoFortyFives', () => {
    // given: 45 lb bar, one 45 lb plate per end (inventory of 2)
    const rungs = ladderFor(lbEntry({ plates: [{ size: 45, count: 2 }] }), 0)

    // then: 45 + 2 x 45 = 135 lb is converted once, as a complete load
    expect(rungs).toEqual([20.41, 61.23])
  })

  it('should_convertEachCompleteLoad_when_pairsOfTwoPointFiveLbStackUp', () => {
    // given: 3 pairs of 2.5 lb plates
    const rungs = ladderFor(lbEntry({ base: 45, plates: [{ size: 2.5, count: 6 }] }), 0)

    // then: 45/50/55/60 lb each equal the single conversion of that complete load
    expect(rungs).toEqual([45, 50, 55, 60].map(lbKg))
    expect(rungs).toEqual([20.41, 22.68, 24.95, 27.22])
  })

  it('should_notAccumulateRoundedKg_when_aPlentifulLbRackSteps', () => {
    // given: 5 lb jumps; 5 lb is 2.27 kg rounded, so ten accumulated steps would read 22.7
    const rungs = ladderFor(lbEntry({ mode: 'PLENTIFUL', base: 0, step: 5 }), lbKg(100) + 1)

    // then
    expect(rungs[9]).toBe(lbKg(50))
    expect(rungs[9]).toBe(22.68)
    expect(rungs).toHaveLength(20)
  })

  it('should_reachOneAndAHalfPoundJumpsPerPair_when_microplatesAreOwned', () => {
    // given: 1.25 and 0.5 lb plates, two of each (one pair each)
    const rungs = ladderFor(
      lbEntry({ plates: [{ size: 1.25, count: 2 }, { size: 0.5, count: 2 }] }), 0)

    // then: pairs give 2.5 and 1.0 lb steps and every load stays on the 0.1 lb grid
    expect(rungs).toEqual([45, 46, 47.5, 48.5].map(lbKg))
  })

  it('should_floorTheInventory_when_theCountIsOdd', () => {
    // 5 plates -> 2 per end; the fifth cannot be mirrored
    expect(ladderFor(lbEntry({ base: 45, plates: [{ size: 10, count: 5 }] }), 0))
      .toEqual([45, 65, 85].map(lbKg))
  })

  it('should_divideByTheMatchedHandles_when_dumbbellsAreLoadable', () => {
    // 8 x 2.5 lb across a pair: 4 per handle, 2 per end
    const rungs = ladderFor(lbEntry({ kind: 'LOADABLE_DUMBBELL', implementCount: 2, base: 5,
      plates: [{ size: 2.5, count: 8 }] }), 0)

    expect(rungs).toEqual([5, 10, 15].map(lbKg))
  })

  it('should_includeBothEnds_when_aLbRangeIsWalkedInNativeSteps', () => {
    const rungs = ladderFor(lbEntry({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', implementCount: 2,
      base: 5, min: 5, max: 20, step: 5 }), 0)

    expect(rungs).toEqual([5, 10, 15, 20].map(lbKg))
  })

  it('should_walkOnTheTenthPoundGrid_when_aLbRangeStepIsFractional', () => {
    const rungs = ladderFor(lbEntry({ mode: 'RANGE', base: 0, min: 2.5, max: 3.1, step: 0.3 }), 0)

    expect(rungs).toEqual([2.5, 2.8, 3.1].map(lbKg))
  })

  it('should_applyNativeAdditionsAndExclusions_when_theEntryIsInPounds', () => {
    const rungs = ladderFor(lbEntry({ mode: 'RANGE', base: 0, min: 10, max: 30, step: 10,
      additions: [12.5], exclusions: [20] }), 0)

    expect(rungs).toEqual([10, 12.5, 30].map(lbKg))
  })

  it('should_respectTheKgCeiling_when_aLbPlentifulRackIsUnbounded', () => {
    const entry = lbEntry({ mode: 'PLENTIFUL', base: 45, step: 5 })

    // 60 lb is 27.2155 kg: a storable 27.22 ceiling reaches it, 27.2 does not
    expect(ladderFor(entry, 27.22).at(-1)).toBe(lbKg(60))
    expect(ladderFor(entry, 27.2).at(-1)).toBe(lbKg(55))
  })

  it('should_yieldNothing_when_aLbPlentifulRackHasNoStep', () => {
    expect(ladderFor(lbEntry({ mode: 'PLENTIFUL', step: null }), 500)).toEqual([])
  })

  it('should_returnTheHighestCountLoad_when_itIsAboveAnyPreviewCeiling', () => {
    const rungs = ladderFor(lbEntry({ plates: [{ size: 45, count: 20 }] }), 1)

    expect(rungs.at(-1)).toBe(lbKg(45 + 2 * 10 * 45))
  })

  it('should_neverReturnAZeroLoad_when_theBaseIsZeroAndNoPlatesExist', () => {
    expect(ladderFor(lbEntry({ base: 0 }), 100)).toEqual([])
  })
})

describe('ladderFor, native kilograms and legacy', () => {
  it('should_matchTheLegacyLadderExactly_when_aNativeKgEntryIsIdentical', () => {
    const plates = [{ sizeKg: 2.5, count: 4 }, { sizeKg: 1.25, count: 4 }]
    const legacy = entry({ kind: 'BARBELL', baseKg: 20, implementCount: 1, plates })
    const native = lbEntry({ unit: 'kg', base: 20, plates: plates.map((p) => ({ size: p.sizeKg, count: p.count })) })

    expect(ladderFor(native, 0)).toEqual(ladderFor(legacy, 0))
    expect(ladderFor(legacy, 0)).toEqual([20, 22.5, 25, 27.5, 30, 32.5, 35])
  })

  it('should_leaveLegacyRungsUnrounded_when_theBaseIsOffTheHundredthGrid', () => {
    // legacy documents are never tightened or quantised by the ladder
    expect(ladderFor(entry({ kind: 'BARBELL', baseKg: 20.005, implementCount: 1, plates: [{ sizeKg: 1.25, count: 2 }] }), 0))
      .toEqual([20.005, 22.505])
  })

  it('should_reportTheLoadInTheEntrysOwnUnit_when_asked_for_rungs', () => {
    const { loads, subs } = subsFor(lbEntry({ plates: [{ size: 45, count: 2 }] }), 0)

    expect(subs.map((sub) => valueOfSub(sub, loads.unit))).toEqual([45, 135])
    expect(subs).toEqual([4500, 13500])
  })
})

const lbBarbell = (): NativeRackEntry => ({
  kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1, step: null, min: null, max: null,
  plates: [{ size: 45, count: 8 }, { size: 1.25, count: 3 }], additions: [], exclusions: [],
})

describe('native per-end helpers and decoding', () => {
  it('should_halveNativeCountsInTheirOwnUnit_when_perEndPlates', () => {
    expect(perEndPlates(lbBarbell())).toEqual([{ sizeKg: 45, count: 4 }, { sizeKg: 1.25, count: 1 }])
  })
  it('should_decode61Point23KgAs135Lb_when_kgToUnit', () => {
    expect(kgToUnit(61.23, 'lb')).toBe(135)
    expect(kgToUnit(60, 'kg')).toBe(60)
  })
  it('should_keepARealShortfallUnrounded_when_theLoadIsNotStorable', () => {
    expect(kgToUnit(61.2, 'lb')).toBeCloseTo(134.92, 2)
  })
  it('should_formatTheRackFigureOnlyWhenUnitsDiffer_when_rackFigure', () => {
    expect(rackFigure(83.91, lbBarbell(), 'kg')).toBe('185 lb')
    expect(rackFigure(83.91, lbBarbell(), 'lb')).toBeNull()
    expect(rackFigure(83.91, null, 'kg')).toBeNull()
    expect(formatIn(1.25, 'lb')).toBe('1.25 lb')
  })
})
