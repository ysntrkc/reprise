import { describe, expect, it } from 'vitest'
import { parseRack, unreadKinds, type RackEntry } from './model'
import { ambiguousKind, implementCountFor, kindName, rackKindsFor, selectEntry, pairName } from './kinds'

// Ruling R4: these fixture helpers are named in the brief's tests but not imported — they are
// ours to define locally.
const barbell = (): RackEntry => ({
  kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1,
  stepKg: null, minKg: null, maxKg: null, plates: [], additions: [], exclusions: [],
})

const loadableDumbbells = (): RackEntry => ({
  kind: 'LOADABLE_DUMBBELL', mode: 'COUNT', baseKg: 2, implementCount: 2,
  stepKg: null, minKg: null, maxKg: null,
  plates: [{ sizeKg: 2, count: 4 }], additions: [], exclusions: [],
})

const fixedDumbbells = (): RackEntry => ({
  kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 4, implementCount: 2,
  stepKg: 2, minKg: 4, maxKg: 40, plates: [], additions: [], exclusions: [],
})

describe('rackKindsFor', () => {
  it('should_returnNull_when_theEquipmentIsAbsent', () => {
    expect(rackKindsFor(null)).toBeNull()
  })

  it('should_returnAnEmptyList_when_theEquipmentIsNotSomethingARackDescribes', () => {
    // given: R49 — cable, machine and body-only are deliberately absent from RACK_KINDS. This is
    // NOT "no opinion" (null) — the rack has an opinion, and it is "nothing here serves this",
    // which must force selectEntry to null regardless of how many entries the place has.
    expect(rackKindsFor('cable')).toEqual([])
    expect(rackKindsFor('machine')).toEqual([])
    expect(rackKindsFor('body only')).toEqual([])
  })

  it('should_returnBothDumbbellKinds_when_theEquipmentIsDumbbell', () => {
    expect(rackKindsFor('dumbbell')).toEqual(['LOADABLE_DUMBBELL', 'FIXED_DUMBBELL'])
  })
})

describe('selectEntry', () => {
  it('should_selectTheMatchingEntry_when_thePlaceDescribesSeveralKinds', () => {
    // given: the case Task 13 made ordinary — a fully described gym
    const entries = [barbell(), loadableDumbbells()]

    // then: each exercise consults its own hardware, not the only entry that happens to exist
    expect(selectEntry(entries, 'barbell')?.kind).toBe('BARBELL')
    expect(selectEntry(entries, 'dumbbell')?.kind).toBe('LOADABLE_DUMBBELL')
  })

  it('should_returnNull_when_theExercisesEquipmentIsNotInTheRack', () => {
    // given: a barbell-only gym and a cable exercise. Today this wrongly returns the barbell.
    expect(selectEntry([barbell()], 'cable')).toBeNull()
  })

  it('should_fallBackToTheSingleEntryRule_when_theEquipmentIsUnknown', () => {
    // given: a custom exercise carries no catalogue equipment, so there is nothing to match on.
    // Preserving the old rule here is what keeps this task from regressing screens 06 and 07.
    expect(selectEntry([barbell()], null)?.kind).toBe('BARBELL')
    expect(selectEntry([barbell(), loadableDumbbells()], null)).toBeNull()
  })

  it('should_returnNull_when_twoEntriesCouldBothServe', () => {
    // given: a gym with both loadable and fixed dumbbells. "Unambiguous or nothing" is preserved,
    // not weakened — consulting the wrong ladder is worse than consulting none.
    expect(selectEntry([loadableDumbbells(), fixedDumbbells()], 'dumbbell')).toBeNull()
  })
})


describe('kindName', () => {
  it.each([
    ['BARBELL', 'Barbell'], ['LOADABLE_DUMBBELL', 'Loadable dumbbells'],
    ['FIXED_DUMBBELL', 'Fixed dumbbells'], ['EZ_CURL_BAR', 'Ez Curl Bar'],
  ])('should_showTheDisplayName_when_kindIs_%s', (kind, name) => {
    expect(kindName(kind)).toBe(name)
  })
})

describe('implementCountFor', () => {
  it.each([['BARBELL', 1], ['LOADABLE_DUMBBELL', 2], ['FIXED_DUMBBELL', 2]])(
    'should_chooseTheImplementCount_when_kindIs_%s', (kind, count) => {
      expect(implementCountFor(String(kind))).toBe(count)
    },
  )
  it('should_leaveTheStoredCountToTheCaller_when_theKindIsUnknown', () => {
    expect(implementCountFor('EZ_CURL_BAR')).toBeUndefined()
  })
})

describe('selectEntry with entries this client cannot read (sub-project 46a)', () => {
  const kgBarbell = parseRack([
    { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1 },
  ])

  it('should_returnNull_when_aHiddenEntryHoldsTheOnlyDifferentKindAndEquipmentIsUnknown', () => {
    // kg BARBELL + hidden lb LOADABLE_DUMBBELL: the single-entry fallback would hand a custom
    // exercise the barbell ladder
    expect(selectEntry(kgBarbell, null, ['LOADABLE_DUMBBELL'])).toBeNull()
  })

  it('should_returnNull_when_aHiddenEntryHoldsTheSameKindAsTheExercise', () => {
    // kg BARBELL + hidden lb BARBELL: two barbells, one of them unreadable
    expect(selectEntry(kgBarbell, 'barbell', ['BARBELL'])).toBeNull()
  })

  it('should_stillSelect_when_theHiddenEntryCannotServeTheExercise', () => {
    expect(selectEntry(kgBarbell, 'barbell', ['LOADABLE_DUMBBELL'])).toBe(kgBarbell[0])
  })
})

describe('selectEntry with native entries (sub-project 46b)', () => {
  const lbBarbell = { kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1 }
  const kgBarbell = { kind: 'BARBELL', mode: 'PLENTIFUL', baseKg: 20, implementCount: 1 }

  it('should_selectTheLbEntry_when_itIsTheOnlyBarbell', () => {
    const doc = [lbBarbell]
    expect(selectEntry(parseRack(doc), 'barbell', unreadKinds(doc))).toMatchObject({ unit: 'lb' })
  })

  it('should_returnNull_when_kgAndLbBarbellsBothCouldServe', () => {
    expect(selectEntry(parseRack([kgBarbell, lbBarbell]), 'barbell')).toBeNull()
  })

  it('should_returnNull_when_anIdentityIsStoredTwice', () => {
    expect(selectEntry(parseRack([lbBarbell, { ...lbBarbell, base: 55 }]), 'barbell')).toBeNull()
    expect(selectEntry(parseRack([lbBarbell, { ...lbBarbell, base: 55 }]), null)).toBeNull()
  })

  it('should_returnNull_when_aMalformedPoundBarbellSitsBesideAKgOne', () => {
    const doc = [kgBarbell, { ...lbBarbell, plates: [{ size: 1.23, count: 2 }] }]
    expect(selectEntry(parseRack(doc), 'barbell', unreadKinds(doc))).toBeNull()
  })

  it('should_notFallBackToTheKgEntry_when_aMalformedPoundEntryIsPresentAndEquipmentIsUnknown', () => {
    const doc = [kgBarbell, { ...lbBarbell, kind: 'LOADABLE_DUMBBELL', base: 45.05 }]
    expect(selectEntry(parseRack(doc), null, unreadKinds(doc))).toBeNull()
  })
})

describe('ambiguousKind', () => {
  const lbBarbell = (): RackEntry => ({ ...barbell(), unit: 'lb', base: 45 } as never)
  it('should_nameTheKind_when_twoEntriesOfItAreDescribed', () => {
    expect(ambiguousKind([barbell(), lbBarbell()], 'barbell')).toBe('BARBELL')
  })
  it('should_nameTheKind_when_anUnreadEntryDuplicatesAReadOne', () => {
    expect(ambiguousKind([lbBarbell()], 'barbell', ['BARBELL'])).toBe('BARBELL')
  })
  it('should_beNull_when_oneEntryOrAnotherKindIsDuplicated', () => {
    expect(ambiguousKind([barbell()], 'barbell')).toBeNull()
    expect(ambiguousKind([barbell(), lbBarbell()], 'dumbbell')).toBeNull()
    expect(ambiguousKind([], 'barbell')).toBeNull()
    expect(ambiguousKind([barbell(), lbBarbell()], null)).toBeNull()
  })
})

describe('pairName', () => {
  it('should_nameTheHardwareInThePlural_when_twoEntriesShareAKind', () => {
    // Given / When / Then
    expect(pairName('BARBELL')).toBe('barbells')
    expect(pairName('LOADABLE_DUMBBELL')).toBe('sets of loadable dumbbells')
    expect(pairName('EZ_BAR')).toBe('ez bar entries')
  })
})
