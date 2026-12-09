import { describe, expect, it } from 'vitest'
import { describeRack, summariseByKind } from './summary'
import type { MirroredRow } from '../../db/schema'

const session = (id: string, placeId: string, entries: object[]): MirroredRow => ({
  id, version: 0, updatedAt: '2026-09-01T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
  data: { placeId, exercises: entries },
})
const kindOf = (id: string) => (id === 'bench' ? 'barbell' : id === 'curl' ? 'dumbbell' : null)

describe('summariseByKind', () => {
  it('should_reportAJumpAndRangePerEquipmentKind_when_bothWereTrained', () => {
    // given: screen 08's "2 kg dumbbell jumps · 2.5 kg plates" comes off this
    const rows = [
      session('s1', 'gym', [{ exerciseId: 'bench', sets: [{ weightKg: 60 }] },
                            { exerciseId: 'curl', sets: [{ weightKg: 16 }] }]),
      session('s2', 'gym', [{ exerciseId: 'bench', sets: [{ weightKg: 62.5 }] },
                            { exerciseId: 'curl', sets: [{ weightKg: 18 }] }]),
    ]

    // when
    const summary = summariseByKind(rows, 'gym', kindOf, ['barbell', 'dumbbell'])

    // then
    expect(summary.kinds).toEqual([
      { kind: 'barbell', smallestJumpKg: 2.5, rangeKg: [60, 62.5], seen: true },
      { kind: 'dumbbell', smallestJumpKg: 2, rangeKg: [16, 18], seen: true },
    ])
    expect(summary.sessions).toBe(2)
  })

  it('should_representAbsenceExplicitly_when_aKindWasNeverTrainedHere', () => {
    // given: screen 08 says "no barbell seen" — an absence the card NAMES, so an omitted entry
    // would force the caller to invent the distinction between "absent" and "not asked about"
    const rows = [session('s1', 'gym', [{ exerciseId: 'curl', sets: [{ weightKg: 16 }] }])]

    // when
    const summary = summariseByKind(rows, 'gym', kindOf, ['barbell', 'dumbbell'])

    // then
    expect(summary.kinds).toContainEqual(
      { kind: 'barbell', smallestJumpKg: null, rangeKg: null, seen: false })
  })

  it('should_haveNoSessionFloor_when_thereIsOnlyOneSession', () => {
    // given: this is a display aggregate, not a suggestion — the floor that governs chips does
    // not govern a card that says what it is
    const rows = [session('s1', 'gym', [{ exerciseId: 'curl', sets: [{ weightKg: 16 }] }])]
    expect(summariseByKind(rows, 'gym', kindOf, ['dumbbell']).kinds[0]!.seen).toBe(true)
  })

  it('should_excludeRowsFromAnotherPlace_when_summarisingOnePlace', () => {
    // given: Finding 4 (final review round) — every fixture above used 'gym' as the only placeId
    // in the whole suite, so `parsed.data.placeId !== placeId` could be deleted and nothing would
    // notice. A second place proves the filter is load-bearing.
    const rows = [
      session('s1', 'gym', [{ exerciseId: 'curl', sets: [{ weightKg: 16 }] }]),
      session('s2', 'other-gym', [{ exerciseId: 'curl', sets: [{ weightKg: 999 }] }]),
    ]

    // when
    const summary = summariseByKind(rows, 'gym', kindOf, ['dumbbell'])

    // then: the other place's session and its wildly different weight never enter this place's card
    expect(summary.kinds).toEqual([
      { kind: 'dumbbell', smallestJumpKg: null, rangeKg: [16, 16], seen: true },
    ])
    expect(summary.sessions).toBe(1)
  })

  it('should_notCountASessionWithNoContribution_when_noSetMatchesATrackedKind', () => {
    // given: Finding 4 — no existing fixture had a row that touched the database but contributed
    // no weight to any tracked kind, so `if (contributed) sessions += 1` could become unconditional
    // and nothing would notice. This exercise matches no kind `kindOf` recognises.
    const rows = [session('s1', 'gym', [{ exerciseId: 'row-machine', sets: [{ weightKg: 40 }] }])]

    // when
    const summary = summariseByKind(rows, 'gym', kindOf, ['barbell', 'dumbbell'])

    // then: the row exists but contributed nothing, so it must not be counted as a session
    expect(summary.sessions).toBe(0)
  })

  it('should_computeAnExactSmallestJump_when_floatKgSubtractionWouldDrift', () => {
    // given: 20.2 - 20.1 is 0.09999999999999787 in float64, not 0.1 — verified in node. Display-only
    // here, but the same bug `inference.ts` had, and the same fix.
    const rows = [20.1, 20.2, 20.35].map((w, i) =>
      session(`s${i}`, 'gym', [{ exerciseId: 'curl', sets: [{ weightKg: w }] }]))

    // when
    const summary = summariseByKind(rows, 'gym', kindOf, ['dumbbell'])

    // then
    expect(summary.kinds[0]!.smallestJumpKg).toBe(0.1)
  })
})


describe('describeRack', () => {
  const rack = (overrides: Partial<import('./model').LegacyRackEntry> = {}): import('./model').LegacyRackEntry => ({
    kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
    plates: [{ sizeKg: 2.5, count: 2 }], stepKg: null, minKg: null, maxKg: null,
    additions: [], exclusions: [], ...overrides,
  })

  it('should_describeTheBarAndDistinctSizes_when_inventoryContainsRepeatedSizes', () => {
    expect(describeRack(rack({ plates: [{ sizeKg: 2.5, count: 2 }, { sizeKg: 2.5, count: 2 }] })))
      .toEqual({ kind: 'Barbell', detail: '20 kg bar · 1 plate size', weights: '3 weights' })
  })

  it('should_countTheActualLadder_when_additionsAndExclusionsArePresent', () => {
    expect(describeRack(rack({ additions: [30, 30], exclusions: [25] })))
      .toEqual({ kind: 'Barbell', detail: '20 kg bar · 1 plate size', weights: '2 weights' })
  })

  it('should_describeHandlesAndPluralSizes_when_theKindIsLoadableDumbbells', () => {
    expect(describeRack(rack({ kind: 'LOADABLE_DUMBBELL', baseKg: 2, implementCount: 2,
      plates: [{ sizeKg: 1, count: 4 }, { sizeKg: 2, count: 4 }] })))
      .toEqual({ kind: 'Loadable dumbbells', detail: '2 kg handles · 2 plate sizes', weights: '4 weights' })
  })

  it('should_describeTheRange_when_theKindIsFixedDumbbells', () => {
    expect(describeRack(rack({ kind: 'FIXED_DUMBBELL', mode: 'RANGE', baseKg: 0,
      minKg: 5, maxKg: 15, stepKg: 5 })))
      .toEqual({ kind: 'Fixed dumbbells', detail: '0 kg handles · 5–15 kg range', weights: '3 weights' })
  })

  it('should_nameAnIncompleteRange_when_theBoundsAreAbsent', () => {
    expect(describeRack(rack({ mode: 'RANGE' })))
      .toEqual({ kind: 'Barbell', detail: '20 kg bar · Range not set', weights: '0 weights' })
  })

  it('should_labelTheBoundedPreview_when_theRackIsFull', () => {
    expect(describeRack(rack({ mode: 'PLENTIFUL', stepKg: 20 })))
      .toEqual({ kind: 'Barbell', detail: '20 kg bar · Full rack · 20 kg jumps', weights: '10 weights up to 200 kg' })
  })

  it('should_omitTheMaximum_when_aFullRackHasNoStep', () => {
    expect(describeRack(rack({ mode: 'PLENTIFUL' })).weights).toBe('0 weights')
  })

  it('should_useTheLastReachableWeight_when_theTopIsExcluded', () => {
    expect(describeRack(rack({ mode: 'PLENTIFUL', stepKg: 20, exclusions: [200] })).weights)
      .toBe('9 weights up to 180 kg')
  })

  it('should_nameAnUnsetStep_when_aFullRackIsIncomplete', () => {
    expect(describeRack(rack({ mode: 'PLENTIFUL' })).detail).toBe('20 kg bar · Full rack · Jump not set')
  })

  it('should_titleCaseUnknownKindsAndUseSingularWeight_when_onlyTheBaseIsReachable', () => {
    expect(describeRack(rack({ kind: 'EZ_CURL_BAR', plates: [] })))
      .toEqual({ kind: 'Ez Curl Bar', detail: '20 kg base · 0 plate sizes', weights: '1 weight' })
  })

  it('should_labelTheActualMaximum_when_fullRackAdditionsExceedThePreviewCeiling', () => {
    expect(describeRack(rack({ mode: 'PLENTIFUL', stepKg: 20, additions: [250] })).weights)
      .toBe('11 weights up to 250 kg')
  })

  describe('native entries (sub-project 46b)', () => {
    const lb = (over: Partial<import('./model').NativeRackEntry> = {}): import('./model').NativeRackEntry => ({
      kind: 'BARBELL', mode: 'COUNT', unit: 'lb', base: 45, implementCount: 1,
      plates: [{ size: 45, count: 4 }, { size: 2.5, count: 2 }], step: null, min: null, max: null,
      additions: [], exclusions: [], ...over,
    })

    it('should_showTheEntryInItsOwnUnit_when_theAccountUnitIsKg', () => {
      expect(describeRack(lb(), 'kg')).toEqual({ kind: 'Barbell', detail: '45 lb bar · 2 plate sizes', weights: '6 weights' })
    })

    it('should_showTheEntryInItsOwnUnit_when_theAccountUnitIsLb', () => {
      expect(describeRack(lb({ mode: 'RANGE', min: 10, max: 50, step: 10 }), 'lb').detail).toBe('45 lb bar · 10–50 lb range')
    })

    it('should_labelTheTopLoadInPounds_when_aFullLbRackIsDescribed', () => {
      expect(describeRack(lb({ mode: 'PLENTIFUL', step: 5 }), 'kg').weights).toMatch(/ up to 440 lb$/)
    })
  })
})
