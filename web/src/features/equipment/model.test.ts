import { describe, expect, it } from 'vitest'
import { mergeRack, parseRack, unreadKinds, type LegacyRackEntry, type NativeRackEntry } from './model'

describe('parseRack', () => {
  it('should_returnNoEntries_when_thePlaceHasNeverBeenDescribed', () => {
    // given: a mirrored place with no rack carries the key as UNDEFINED, not null — Jackson's
    // default-property-inclusion omits nulls. `=== null` here is the bug this test exists to stop.
    expect(parseRack(undefined)).toEqual([])
    expect(parseRack(null)).toEqual([])
  })

  it('should_fillEveryOptionalField_when_theServerOmittedThem', () => {
    // given: only the fields COUNT mode needs
    const parsed = parseRack([
      { kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
        plates: [{ sizeKg: 2, count: 4 }, { sizeKg: 1, count: 8 }] },
    ])

    // then: the absent optionals normalise, so no caller has to distinguish absent from null
    expect(parsed[0]).toMatchObject({ stepKg: null, minKg: null, maxKg: null,
                                      additions: [], exclusions: [] })
  })

  it('should_dropAnUnparseableEntry_when_oneEntryIsMalformed', () => {
    // given: a rack is not worth losing entirely because one entry is wrong; the others still
    // describe real equipment. This mirrors how the pull drops one bad row rather than the page.
    const parsed = parseRack([
      { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1, stepKg: 2.5 },
      { kind: 'BARBELL', mode: 'NONSENSE', baseKg: 20, implementCount: 1 },
    ])

    // then
    expect(parsed).toHaveLength(1)
    expect(parsed[0]!.kind).toBe('BARBELL')
  })

  it('should_dropAnEntry_when_aPlateCountIsPathologicallyLarge', () => {
    // given: a fat-fingered stepper value — no real gym owns more than 100 of one plate size, and
    // the bound belongs here, at the parse boundary, not in ladder.ts's arithmetic.
    const parsed = parseRack([
      { kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
        plates: [{ sizeKg: 1, count: 99999 }] },
    ])

    // then: dropped visibly and recoverably, same as any other malformed entry
    expect(parsed).toHaveLength(0)
  })
})

const poundBarbell = {
  kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
  plates: [{ size: 45, count: 4 }],
}
const kgDumbbell = { kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2 }

describe('native-unit entries (sub-project 46b)', () => {
  it('should_readAValidPoundEntryWithoutConverting_when_parsingTheRack', () => {
    const [barbell, dumbbell] = parseRack([poundBarbell, kgDumbbell])

    expect(barbell).toMatchObject({ kind: 'BARBELL', unit: 'lb', base: 45, plates: [{ size: 45, count: 4 }],
      step: null, min: null, max: null, additions: [], exclusions: [] })
    expect(barbell).not.toHaveProperty('baseKg')
    expect(dumbbell).not.toHaveProperty('unit')
    expect(dumbbell).toMatchObject({ baseKg: 2 })
  })

  it.each([
    ['COUNT', { mode: 'COUNT', plates: [{ size: 1.25, count: 2 }, { size: 0.5, count: 2 }] }],
    ['RANGE', { mode: 'RANGE', min: 5, max: 50, step: 2.5 }],
    ['PLENTIFUL', { mode: 'PLENTIFUL', step: 5 }],
  ])('should_readLbMode_%s', (_name, over) => {
    expect(parseRack([{ ...poundBarbell, plates: undefined, ...over }])).toHaveLength(1)
  })

  it('should_readNativeKilograms_when_theUnitIsKg', () => {
    const [entry] = parseRack([{ ...poundBarbell, unit: 'kg', base: 20, plates: [{ size: 1.25, count: 2 }] }])

    expect(entry).toMatchObject({ unit: 'kg', base: 20 })
  })

  it.each([
    ['a legacy name beside a unit', { ...kgDumbbell, unit: 'lb' }],
    ['a native name without a unit', { ...kgDumbbell, base: 2 }],
    ['a legacy plate in a native entry', { ...poundBarbell, plates: [{ sizeKg: 20, count: 2 }] }],
    ['a native plate in a legacy entry', { ...kgDumbbell, plates: [{ size: 2, count: 2 }] }],
    ['a base off the 0.1 lb grid', { ...poundBarbell, base: 45.05 }],
    ['a step off the 0.1 lb grid', { ...poundBarbell, mode: 'PLENTIFUL', step: 0.05 }],
    ['a range bound off the grid', { ...poundBarbell, mode: 'RANGE', min: 5, max: 20.25, step: 5 }],
    ['an addition off the grid', { ...poundBarbell, additions: [12.34] }],
    ['a plate off the 0.05 lb grid', { ...poundBarbell, plates: [{ size: 1.23, count: 2 }] }],
    ['a negative base', { ...poundBarbell, base: -1 }],
    ['an unknown unit', { ...poundBarbell, unit: 'stone' }],
    ['more than 100 of a plate', { ...poundBarbell, plates: [{ size: 45, count: 101 }] }],
    ['a fractional plate count', { ...poundBarbell, plates: [{ size: 45, count: 1.5 }] }],
    ['more than twelve plate sizes', { ...poundBarbell,
      plates: Array.from({ length: 13 }, (_, i) => ({ size: i + 1, count: 2 })) }],
    ['a repeated plate size', { ...poundBarbell, plates: [{ size: 45, count: 2 }, { size: 45, count: 2 }] }],
  ])('should_notReadTheEntry_when_it_has_%s', (_name, entry) => {
    expect(parseRack([entry])).toEqual([])
  })

  it('should_acceptTheMicroplates_when_theyAreOnTheFiveHundredthGrid', () => {
    expect(parseRack([{ ...poundBarbell, plates: [{ size: 1.25, count: 2 }, { size: 0.5, count: 2 }] }])).toHaveLength(1)
  })

  it('should_notTightenLegacyKilograms_when_theyAreFractional', () => {
    expect(parseRack([{ ...kgDumbbell, baseKg: 2.123, stepKg: 0.333 }])).toHaveLength(1)
  })

  it('should_keepBothEntries_when_aKgAndAnLbBarbellShareAKind', () => {
    const kgBarbell = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1, stepKg: 2.5 }

    expect(parseRack([kgBarbell, poundBarbell]).map((e) => e.unit ?? 'kg')).toEqual(['kg', 'lb'])
  })

  it('should_keepDuplicateIdentities_when_parsing', () => {
    expect(parseRack([poundBarbell, poundBarbell])).toHaveLength(2)
  })
})

describe('mergeRack', () => {
  it('should_appendEntriesTheClientCannotRead_when_savingEditedEntries', () => {
    const edited = parseRack([kgDumbbell])

    const merged = mergeRack([kgDumbbell, poundBarbell], edited)

    expect(merged[1]).toEqual(poundBarbell)
    expect(merged).toHaveLength(2)
  })

  it('should_keepUnmodelledFieldsOfAnEditedEntry_when_savingIt', () => {
    const raw = [{ ...kgDumbbell, futureField: 'x' }]
    const edited = parseRack(raw).map((e) => ({ ...e, baseKg: 3 }))

    expect(mergeRack(raw, edited)[0]).toMatchObject({ baseKg: 3, futureField: 'x' })
  })

  it('should_keepAnEntryWithAnUnknownMode_when_otherEntriesAreEdited', () => {
    const future = { kind: 'CABLE', mode: 'TIERED', baseKg: 0, implementCount: 1 }

    expect(mergeRack([future, kgDumbbell], parseRack([kgDumbbell]))).toContainEqual(future)
  })

  it('should_dropAnEditedAwayEntry_when_theUserRemovedIt', () => {
    expect(mergeRack([kgDumbbell], [])).toEqual([])
  })

  it('should_returnJustTheEditedEntries_when_nothingWasStored', () => {
    const edited = parseRack([kgDumbbell])
    expect(mergeRack(undefined, edited)).toEqual(edited)
  })
})

describe('mergeRack with native entries (sub-project 46b)', () => {
  const kgBarbell = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1, stepKg: 2.5,
    kgFuture: 'k', plates: [{ sizeKg: 5, count: 2, plateFuture: 'kp' }] }
  const lbBarbell = { ...poundBarbell, mode: 'PLENTIFUL', step: 5, lbFuture: 'l',
    plates: [{ size: 45, count: 4, plateFuture: 'a' }, { size: 25, count: 2, plateFuture: 'b' }] }

  it('should_editEachBarbellIndependently_when_kgAndLbShareAKind', () => {
    const [kg, lb] = parseRack([kgBarbell, lbBarbell]) as [LegacyRackEntry, NativeRackEntry]

    const merged = mergeRack([kgBarbell, lbBarbell], [{ ...kg, baseKg: 15 }, { ...lb, base: 35 }])

    expect(merged[0]).toMatchObject({ baseKg: 15, kgFuture: 'k' })
    expect(merged[0]).not.toHaveProperty('unit')
    expect(merged[1]).toMatchObject({ unit: 'lb', base: 35, lbFuture: 'l' })
    expect(merged[1]).not.toHaveProperty('baseKg')
  })

  it('should_notSwapFutureFields_when_theEditedOrderChanges', () => {
    const [kg, lb] = parseRack([kgBarbell, lbBarbell]) as [LegacyRackEntry, NativeRackEntry]

    const merged = mergeRack([kgBarbell, lbBarbell], [lb, kg])

    expect(merged[0]).toMatchObject({ unit: 'lb', lbFuture: 'l' })
    expect(merged[1]).toMatchObject({ baseKg: 20, kgFuture: 'k' })
  })

  it('should_roundTripUnknownPlateFields_by_nativeSize_when_platesAreReordered', () => {
    const [lb] = parseRack([lbBarbell]) as [NativeRackEntry]

    const merged = mergeRack([lbBarbell], [{ ...lb, plates: [lb.plates[1]!, lb.plates[0]!] }])

    expect(merged[0]).toMatchObject({ plates: [
      { size: 25, count: 2, plateFuture: 'b' }, { size: 45, count: 4, plateFuture: 'a' }] })
  })

  it('should_roundTripUnknownLegacyPlateFields_when_savingAnEntry', () => {
    const [kg] = parseRack([kgBarbell]) as [LegacyRackEntry]

    expect(mergeRack([kgBarbell], [kg])[0]).toMatchObject({ plates: [{ sizeKg: 5, count: 2, plateFuture: 'kp' }] })
  })

  it('should_keepAMalformedPoundEntry_when_otherEntriesAreEdited', () => {
    const malformed = { ...poundBarbell, plates: [{ size: 1.23, count: 2 }] }
    const edited = parseRack([kgDumbbell])

    expect(mergeRack([kgDumbbell, malformed], edited)).toContainEqual(malformed)
  })

  it('should_keepAModelledNativeEntry_when_theEditorOmitsIt', () => {
    expect(mergeRack([lbBarbell, kgDumbbell], parseRack([kgDumbbell]))).toContainEqual(lbBarbell)
    expect(mergeRack([lbBarbell], [])).toEqual([lbBarbell])
  })

  it('should_keepEveryCopyUntouched_when_anIdentityIsStoredTwice', () => {
    const other = { ...lbBarbell, base: 55 }
    const edited = parseRack([lbBarbell, other])

    const merged = mergeRack([lbBarbell, other], edited.map((e) => ({ ...e, base: 1 })))

    expect(merged).toEqual([lbBarbell, other])
  })

  it('should_notInheritStoredFieldsTwice_when_anEditorAddsASecondOfAnIdentity', () => {
    const [lb] = parseRack([lbBarbell]) as [NativeRackEntry]

    const merged = mergeRack([lbBarbell], [lb, { ...lb, base: 40 }])

    expect(merged[0]).toMatchObject({ lbFuture: 'l' })
    expect(merged[1]).not.toHaveProperty('lbFuture')
    expect(merged).toHaveLength(2)
  })
})

describe('unreadKinds', () => {
  it('should_beEmpty_when_everyUnitBearingEntryIsModelled', () => {
    expect(unreadKinds([poundBarbell, kgDumbbell])).toEqual([])
  })

  it('should_listTheKind_when_aPoundEntryIsMalformed', () => {
    expect(unreadKinds([{ ...poundBarbell, plates: [{ size: 1.23, count: 2 }] }, kgDumbbell])).toEqual(['BARBELL'])
  })

  it('should_listTheKind_when_anEntryNamesAUnitWithLegacyFields', () => {
    expect(unreadKinds([{ ...kgDumbbell, unit: 'lb' }])).toEqual(['LOADABLE_DUMBBELL'])
  })

  it('should_listAnEmptyKind_when_aUnitBearingEntryHasNoKind', () => {
    expect(unreadKinds([{ unit: 'lb' }])).toEqual([''])
  })

  it('should_beEmpty_when_nothingIsHidden', () => {
    expect(unreadKinds(undefined)).toEqual([])
    expect(unreadKinds([kgDumbbell])).toEqual([])
  })
})

describe('mergeRack explicit native removals (46b)', () => {
  const lb = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1 }
  const kg = { kind: 'BARBELL', mode: 'COUNT', unit: 'kg', base: 20, implementCount: 1 }

  it('should_dropOnlyTheNamedNativeEntry_when_aRemovalIsGiven', () => {
    expect(mergeRack([lb, kg], [], ['BARBELL|lb'])).toEqual([kg])
  })

  it('should_keepTheEntry_when_theEditAlsoCarriesTheRemovedKey', () => {
    expect(mergeRack([lb], parseRack([lb]), ['BARBELL|lb'])).toHaveLength(1)
  })

  it('should_keepOmittedNativeEntries_when_noRemovalIsGiven', () => {
    expect(mergeRack([lb, kg], [])).toEqual([lb, kg])
  })
})

describe('native maxima (sub-project 46b task 11)', () => {
  const lb = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1 }

  it.each(['kg', 'lb'])('should_acceptAPlateSizeOfOneHundredThousand_when_%s', (unit) => {
    expect(parseRack([{ ...lb, unit, plates: [{ size: 100000, count: 1 }] }])).toHaveLength(1)
  })

  it.each(['kg', 'lb'])('should_rejectAPlateSizeAboveTheMaximum_when_%s', (unit) => {
    expect(parseRack([{ ...lb, unit, plates: [{ size: 100000.1, count: 1 }] }])).toHaveLength(0)
  })

  it('should_rejectNativeAdditionsAndExclusionsAboveTheMaximum', () => {
    expect(parseRack([{ ...lb, unit: 'kg', additions: [100000.1] }])).toHaveLength(0)
    expect(parseRack([{ ...lb, unit: 'kg', exclusions: [100000.1] }])).toHaveLength(0)
    expect(parseRack([{ ...lb, unit: 'kg', additions: [100000] }])).toHaveLength(1)
  })

  it('should_leaveLegacyPlateLimitsUnchanged', () => {
    expect(parseRack([{ ...kgDumbbell, plates: [{ sizeKg: 100000.1, count: 1 }] }])).toHaveLength(1)
  })
})

describe('unreadKinds with unreadable entries that name no unit (task 11)', () => {
  it('should_listTheKind_when_aNoUnitEntryIsMalformed', () => {
    expect(unreadKinds([{ kind: 'BARBELL', mode: 'COUNT', baseKg: -1, implementCount: 1 }, poundBarbell])).toEqual(['BARBELL'])
  })

  it('should_stayEmpty_when_everyNoUnitEntryIsReadable', () => {
    expect(unreadKinds([kgDumbbell])).toEqual([])
  })
})

describe('mergeRack across wire forms (task 11)', () => {
  it('should_notMixWireForms_when_aLegacyEntryIsReplacedByANativeOneOfTheSameIdentity', () => {
    const legacy = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1, stepKg: 2.5 }
    const native = { kind: 'BARBELL', mode: 'PLENTIFUL', unit: 'kg', base: 20, implementCount: 1, step: 2.5 }

    const merged = mergeRack([legacy], parseRack([native])) as Record<string, unknown>[]

    expect(merged).toHaveLength(1)
    expect(merged[0]).not.toHaveProperty('baseKg')
    expect(merged[0]).toMatchObject({ unit: 'kg', base: 20 })
  })
})
