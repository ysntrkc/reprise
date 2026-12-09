import { describe, expect, it } from 'vitest'
import { clearDangling, groupAdjacent, isLinkedAt, linkAt, unlinkAt, type Groupable } from './supersets'

const GROUP_A = '018f0000-0000-7000-8000-00000000000a'
const GROUP_B = '018f0000-0000-7000-8000-00000000000b'

/** The minimal shape the rule needs. Deliberately not a session or routine draft: the point of
 *  this module is that it works on anything carrying these two fields. */
function entry(orderIndex: number, supersetGroup: string | null): Groupable & { id: string } {
  return { id: `e-${orderIndex}`, orderIndex, supersetGroup }
}

/**
 * An entry whose `supersetGroup` field is *omitted*, not set to `null` — the shape a routine
 * exercise with no superset actually arrives in from the server. `application.yml` sets
 * `default-property-inclusion: non_null`, so Jackson drops a null `supersetGroup` from the JSON
 * response entirely; `exercisesFromRowData`'s unchecked cast then hands the rule a real
 * `undefined`, not a `null`, for every such entry pulled into the mirror.
 */
function undefinedEntry(orderIndex: number): Groupable & { id: string } {
  return { id: `e-${orderIndex}`, orderIndex, supersetGroup: undefined }
}

describe('groupAdjacent', () => {
  it('should_formOneUnit_when_adjacentEntriesShareAGroup', () => {
    // given / when
    const groups = groupAdjacent([entry(0, GROUP_A), entry(1, GROUP_A), entry(2, null)])

    // then
    expect(groups).toHaveLength(2)
    expect(groups[0]?.exercises.map((e) => e.id)).toEqual(['e-0', 'e-1'])
    expect(groups[1]?.exercises.map((e) => e.id)).toEqual(['e-2'])
  })

  it('should_formTwoUnits_when_theSameKeyIsNotAdjacent', () => {
    // given: same key either side of an unrelated entry. Merging them would reorder the list.
    // when
    const groups = groupAdjacent([entry(0, GROUP_A), entry(1, null), entry(2, GROUP_A)])

    // then
    expect(groups).toHaveLength(3)
  })

  it('should_neverJoinNullKeys_when_adjacentEntriesAreBothUngrouped', () => {
    // given / when
    const groups = groupAdjacent([entry(0, null), entry(1, null)])

    // then: null is the absence of a group, not a group everyone shares
    expect(groups).toHaveLength(2)
  })

  it('should_groupByOrderIndex_when_theArrayIsOutOfOrder', () => {
    // given: the rule is defined on orderIndex, so it sorts before folding
    // when
    const groups = groupAdjacent([entry(2, null), entry(0, GROUP_A), entry(1, GROUP_A)])

    // then
    expect(groups[0]?.exercises.map((e) => e.id)).toEqual(['e-0', 'e-1'])
  })

  it('should_neverJoinUndefinedKeys_when_adjacentEntriesOmitTheField', () => {
    // given: a routine with no supersets, pulled from the server — `default-property-inclusion:
    // non_null` means every one of these entries' `supersetGroup` is omitted, i.e. `undefined`,
    // not `null`. Without the fix, `undefined !== null && undefined === undefined` is true and
    // every adjacent pair in every existing routine would report as already supersetted.
    // when
    const groups = groupAdjacent([undefinedEntry(0), undefinedEntry(1)])

    // then: two separate units, not one pair
    expect(groups).toHaveLength(2)
  })

  it('should_neverJoinAnUndefinedKeyWithARealOne_when_theyAreAdjacent', () => {
    // given: one entry with no group (omitted field) beside one that genuinely carries a key
    // when
    const groups = groupAdjacent([undefinedEntry(0), entry(1, GROUP_A)])

    // then
    expect(groups).toHaveLength(2)
  })

  it('should_returnNothing_when_theListIsEmpty', () => {
    // given / when / then
    expect(groupAdjacent([])).toEqual([])
  })
})

describe('clearDangling', () => {
  it('should_clearTheKey_when_itSurvivesInARunOfOne', () => {
    // given: GROUP_A on one entry with no neighbour sharing it — what a reorder strands
    // when
    const cleared = clearDangling([entry(0, GROUP_A), entry(1, null)])

    // then
    expect(cleared[0]?.supersetGroup).toBeNull()
  })

  it('should_keepTheKey_when_aNeighbourSharesIt', () => {
    // given / when
    const cleared = clearDangling([entry(0, GROUP_A), entry(1, GROUP_A)])

    // then
    expect(cleared.map((e) => e.supersetGroup)).toEqual([GROUP_A, GROUP_A])
  })

  it('should_clearBothStrandedKeys_when_aReorderSplitsTwoGroupsApart', () => {
    // given: A and B each stranded — the state a single move between two pairs produces
    // when
    const cleared = clearDangling([entry(0, GROUP_A), entry(1, GROUP_B)])

    // then
    expect(cleared.map((e) => e.supersetGroup)).toEqual([null, null])
  })

  it('should_beIdempotent_when_appliedTwice', () => {
    // given: submit runs the rule again over a list a reorder already cleaned
    const once = clearDangling([entry(0, GROUP_A), entry(1, null), entry(2, GROUP_A)])

    // when
    const twice = clearDangling(once)

    // then
    expect(twice).toEqual(once)
  })

  it('should_notMutateItsInput_when_clearingAKey', () => {
    // given
    const input = [entry(0, GROUP_A), entry(1, null)]

    // when
    clearDangling(input)

    // then
    expect(input[0]?.supersetGroup).toBe(GROUP_A)
  })

  it('should_leaveUndefinedEntriesAlone_when_noAdjacentNeighbourSharesAKey', () => {
    // given: an ordinary pulled routine with no supersets at all — every entry's field is omitted
    // when: the rule must not crash on `undefined`, and must not treat the pair as already linked
    const cleared = clearDangling([undefinedEntry(0), undefinedEntry(1)])

    // then: both left as they were — still no group, nothing rewritten, nothing thrown
    expect(cleared.map((e) => e.supersetGroup)).toEqual([undefined, undefined])
  })

  it('should_returnTheListUnchanged_when_itHasNoGroup', () => {
    // given / when / then
    expect(clearDangling([])).toEqual([])
    expect(clearDangling([entry(0, null)])).toEqual([entry(0, null)])
  })
})

describe('isLinkedAt', () => {
  it('should_reportLinked_when_theTwoEntriesEitherSideShareAKey', () => {
    // given / when / then
    expect(isLinkedAt([entry(0, GROUP_A), entry(1, GROUP_A)], 0)).toBe(true)
  })

  it('should_reportUnlinked_when_theGapIsPastTheEndOfTheList', () => {
    // given: n entries have n-1 gaps, so gap 1 does not exist for a list of two
    // when / then
    expect(isLinkedAt([entry(0, GROUP_A), entry(1, GROUP_A)], 1)).toBe(false)
  })

  it('should_reportUnlinked_when_bothSidesAreNull', () => {
    // given / when / then
    expect(isLinkedAt([entry(0, null), entry(1, null)], 0)).toBe(false)
  })

  it('should_reportUnlinked_when_bothSidesOmitTheField', () => {
    // given: the shape an ordinary pulled routine's entries actually have — `undefined`, not
    // `null`. `undefined === undefined` is true, so a strict `!== null` guard alone is not enough.
    // when / then
    expect(isLinkedAt([undefinedEntry(0), undefinedEntry(1)], 0)).toBe(false)
  })

  it('should_reportUnlinked_when_oneSideOmitsTheFieldAndTheOtherCarriesARealKey', () => {
    // given / when / then
    expect(isLinkedAt([undefinedEntry(0), entry(1, GROUP_A)], 0)).toBe(false)
  })
})

describe('linkAt', () => {
  it('should_mintOneSharedKey_when_joiningTwoUngroupedEntries', () => {
    // given / when
    const linked = linkAt([entry(0, null), entry(1, null)], 0)

    // then
    expect(linked[0]?.supersetGroup).not.toBeNull()
    expect(linked[0]?.supersetGroup).toBe(linked[1]?.supersetGroup)
  })

  // The `undefinedEntry` case the other three rules already carry, completed here: linking two
  // neighbours from an ordinary *pulled* routine, where both omit the field entirely. It works via
  // the `?? uuidv7()` fallback — `undefined ?? undefined ?? uuidv7()` mints, exactly as two nulls
  // do — and this is the only rule where the nullish coalescing, rather than a `!= null` guard, is
  // what carries it.
  it('should_mintOneSharedKey_when_bothNeighboursOmitTheFieldEntirely', () => {
    // given / when
    const linked = linkAt([undefinedEntry(0), undefinedEntry(1)], 0)

    // then: one real key on both, not `undefined` left on either
    expect(linked[0]?.supersetGroup).toBeTypeOf('string')
    expect(linked[0]?.supersetGroup).toBe(linked[1]?.supersetGroup)
  })

  it('should_extendTheExistingGroup_when_theNeighbourIsAlreadyGrouped', () => {
    // given: 0 and 1 are already a pair; the user now links gap 1 to pull 2 in.
    // Minting a second key here would give entry 1 two keys to hold and one join would vanish.
    const pair = [entry(0, GROUP_A), entry(1, GROUP_A), entry(2, null)]

    // when
    const linked = linkAt(pair, 1)

    // then: one unit of three, not a pair plus a pair
    expect(linked.map((e) => e.supersetGroup)).toEqual([GROUP_A, GROUP_A, GROUP_A])
    expect(groupAdjacent(linked)).toHaveLength(1)
  })

  it('should_mergeBothRuns_when_theGapSitsBetweenTwoExistingGroups', () => {
    // given: A on 0-1, B on 2-3, and the user links the gap between them
    const two = [entry(0, GROUP_A), entry(1, GROUP_A), entry(2, GROUP_B), entry(3, GROUP_B)]

    // when
    const linked = linkAt(two, 1)

    // then: one unit of four, all under a single key
    expect(groupAdjacent(linked)).toHaveLength(1)
    expect(new Set(linked.map((e) => e.supersetGroup)).size).toBe(1)
  })

  it('should_returnTheListUnchanged_when_theGapDoesNotExist', () => {
    // given
    const entries = [entry(0, null), entry(1, null)]

    // when / then
    expect(linkAt(entries, 5)).toBe(entries)
  })
})

describe('unlinkAt', () => {
  it('should_clearBothKeys_when_splittingAPair', () => {
    // given / when
    const split = unlinkAt([entry(0, GROUP_A), entry(1, GROUP_A)], 0)

    // then: each side is now a run of one, and a superset of one is not a superset
    expect(split.map((e) => e.supersetGroup)).toEqual([null, null])
  })

  it('should_leaveAValidPair_when_splittingTheHeadOffAChainOfThree', () => {
    // given: one unit of three
    const chain = [entry(0, GROUP_A), entry(1, GROUP_A), entry(2, GROUP_A)]

    // when: split at gap 0
    const split = unlinkAt(chain, 0)

    // then: entry 0 stands alone with no key; 1 and 2 remain one unit
    expect(split[0]?.supersetGroup).toBeNull()
    expect(split[1]?.supersetGroup).not.toBeNull()
    expect(split[1]?.supersetGroup).toBe(split[2]?.supersetGroup)
    expect(groupAdjacent(split)).toHaveLength(2)
  })

  it('should_leaveAValidPair_when_splittingTheTailOffAChainOfThree', () => {
    // given
    const chain = [entry(0, GROUP_A), entry(1, GROUP_A), entry(2, GROUP_A)]

    // when: split at gap 1
    const split = unlinkAt(chain, 1)

    // then
    expect(split[0]?.supersetGroup).toBe(split[1]?.supersetGroup)
    expect(split[2]?.supersetGroup).toBeNull()
  })

  it('should_returnTheListUnchanged_when_theGapIsNotLinked', () => {
    // given
    const entries = [entry(0, null), entry(1, null)]

    // when / then
    expect(unlinkAt(entries, 0)).toBe(entries)
  })
})
