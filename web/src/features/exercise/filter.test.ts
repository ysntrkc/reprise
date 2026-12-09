import { describe, expect, it } from 'vitest'
import type { CatalogueExercise } from './catalogue'
import { EMPTY_CRITERIA, filterExercises, rankExercises } from './filter'

function exercise(overrides: Partial<CatalogueExercise>): CatalogueExercise {
  return {
    id: '018f0000-0000-7000-8000-000000000001',
    name: 'Barbell Squat',
    force: 'push',
    level: 'intermediate',
    mechanic: 'compound',
    equipment: 'barbell',
    category: 'strength',
    primaryMuscles: ['quadriceps'],
    secondaryMuscles: ['glutes'],
    instructions: [],
    source: 'CATALOGUE',
    ownerId: null,
    defaultKind: 'STRENGTH',
    licenseCode: null,
    licenseAuthor: null,
    sourceUrl: null,
    imagePaths: [],
    version: 0,
    ...overrides,
  }
}

const SQUAT = exercise({ id: 'a', name: 'Barbell Squat' })
const CURL = exercise({ id: 'b', name: 'Cable Curl', equipment: 'cable', primaryMuscles: ['biceps'], level: 'advanced' })
const MINE = exercise({ id: 'c', name: 'Sled Drag', equipment: 'sled', ownerId: 'user-1', category: 'cardio' })

describe('filterExercises', () => {
  it('should_returnEverything_when_theCriteriaAreEmpty', () => {
    // given / when: a blank `q` is browsing, not "no matches" — the opposite of the picker.
    const found = filterExercises([SQUAT, CURL, MINE], EMPTY_CRITERIA)

    // then
    expect(found).toHaveLength(3)
  })

  it('should_matchTheNameCaseInsensitively_when_qIsGiven', () => {
    // given / when
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, q: 'CURL' })

    // then
    expect(found.map((e) => e.id)).toEqual(['b'])
  })

  it('should_matchOnEquipment_when_equipmentIsGiven', () => {
    // given / when
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, equipment: 'cable' })

    // then
    expect(found.map((e) => e.id)).toEqual(['b'])
  })

  it('should_ignoreSecondaryMuscles_when_muscleIsGiven', () => {
    // given: SQUAT works glutes secondarily. The API filters primaries only, and a client that
    // matched secondaries too would return rows the same filter cannot return server-side.
    // when
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, muscle: 'glutes' })

    // then
    expect(found).toEqual([])
  })

  it('should_matchOnPrimaryMuscles_when_muscleIsGiven', () => {
    // given / when
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, muscle: 'biceps' })

    // then
    expect(found.map((e) => e.id)).toEqual(['b'])
  })

  it('should_returnOnlyOwnedRows_when_ownedOnlyIsSet', () => {
    // given / when: a catalogue row carries a null ownerId.
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, ownedOnly: true })

    // then
    expect(found.map((e) => e.id)).toEqual(['c'])
  })

  it('should_matchOnCategory_when_categoryIsGiven', () => {
    // given / when: MINE carries a distinct category.
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, category: 'cardio' })

    // then
    expect(found.map((e) => e.id)).toEqual(['c'])
  })

  it('should_matchOnLevel_when_levelIsGiven', () => {
    // given / when: CURL carries a distinct level.
    const found = filterExercises([SQUAT, CURL, MINE], { ...EMPTY_CRITERIA, level: 'advanced' })

    // then
    expect(found.map((e) => e.id)).toEqual(['b'])
  })

  it('should_applyEveryCriterionTogether_when_severalAreGiven', () => {
    // given: three foils, each differing from the target on exactly ONE criterion, so dropping any
    // single criterion from the implementation changes the result. A combined test whose criteria
    // do not each discriminate proves nothing about conjunction.
    const target = exercise({ id: 'target', name: 'Barbell Squat', equipment: 'barbell', level: 'intermediate' })
    const wrongName = exercise({ id: 'wrongName', name: 'Barbell Row', equipment: 'barbell', level: 'intermediate' })
    const wrongEquipment = exercise({ id: 'wrongEquipment', name: 'Goblet Squat', equipment: 'dumbbell', level: 'intermediate' })
    const wrongLevel = exercise({ id: 'wrongLevel', name: 'Paused Squat', equipment: 'barbell', level: 'advanced' })

    // when
    const found = filterExercises([target, wrongName, wrongEquipment, wrongLevel], {
      ...EMPTY_CRITERIA,
      q: 'squat',
      equipment: 'barbell',
      level: 'intermediate',
    })

    // then
    expect(found.map((e) => e.id)).toEqual(['target'])
  })

  it('should_sortByName_when_severalMatch', () => {
    // given / when
    const found = filterExercises([MINE, CURL, SQUAT], EMPTY_CRITERIA)

    // then
    expect(found.map((e) => e.name)).toEqual(['Barbell Squat', 'Cable Curl', 'Sled Drag'])
  })

  it('should_notMutateItsInput_when_itSorts', () => {
    // given
    const input = [MINE, CURL, SQUAT]

    // when
    filterExercises(input, EMPTY_CRITERIA)

    // then
    expect(input.map((e) => e.id)).toEqual(['c', 'b', 'a'])
  })

  it('should_matchByTokens_when_theWordsAreNotAdjacentInTheName', () => {
    // given
    const bench = exercise({ id: 'bench', name: 'Barbell Bench Press - Medium Grip' })

    // when
    const found = filterExercises([SQUAT, bench], { ...EMPTY_CRITERIA, q: 'bench press' })

    // then
    expect(found.map((e) => e.id)).toEqual(['bench'])
  })

  it('should_matchByTokens_when_theWordsAreOutOfOrder', () => {
    // given
    const bench = exercise({ id: 'bench', name: 'Barbell Bench Press - Medium Grip' })

    // when
    const found = filterExercises([SQUAT, bench], { ...EMPTY_CRITERIA, q: 'press bench' })

    // then
    expect(found.map((e) => e.id)).toEqual(['bench'])
  })
})

describe('rankExercises', () => {
  const none: ReadonlyMap<string, number> = new Map()
  const ids = (list: CatalogueExercise[]) => list.map((e) => e.id)

  it('should_rankBarbellSquatBeforeBarbellFullSquat_when_searchingSquat', () => {
    // given: both names have "squat" at a word start; the shorter name wins
    const full = exercise({ id: 'full', name: 'Barbell Full Squat' })
    const plain = exercise({ id: 'plain', name: 'Barbell Squat' })

    // when
    const ranked = rankExercises([full, plain], 'squat', none)

    // then
    expect(ids(ranked)).toEqual(['plain', 'full'])
  })

  it('should_rankLegPressFirst_when_searchingLegPress', () => {
    // given
    const calf = exercise({ id: 'calf', name: 'Leg Press Calf Raise' })
    const sled = exercise({ id: 'sled', name: 'Sled Leg Press' })
    const exact = exercise({ id: 'exact', name: 'Leg Press' })

    // when
    const ranked = rankExercises([sled, calf, exact], 'leg press', none)

    // then: exact, then name prefix, then word start
    expect(ids(ranked)).toEqual(['exact', 'calf', 'sled'])
  })

  it('should_orderTheTiersExactPrefixWordStartSubstringTokens_when_searching', () => {
    // given
    const tokens = exercise({ id: 'tokens', name: 'Squat Hack Wide' })
    const substring = exercise({ id: 'substring', name: 'Whack Squat' })
    const wordStart = exercise({ id: 'wordStart', name: 'Wide Hack Squat' })
    const prefix = exercise({ id: 'prefix', name: 'Hack Squat Wide' })
    const exact = exercise({ id: 'exact', name: 'Hack Squat' })

    // when
    const ranked = rankExercises([tokens, substring, wordStart, prefix, exact], 'hack squat', none)

    // then
    expect(ids(ranked)).toEqual(['exact', 'prefix', 'wordStart', 'substring', 'tokens'])
  })

  it('should_putASubstringMatchAfterAWordStartMatch_when_searching', () => {
    // given
    const inside = exercise({ id: 'inside', name: 'Bodysquat' })
    const wordStart = exercise({ id: 'wordStart', name: 'Zercher Squat Variation Long' })

    // when
    const ranked = rankExercises([inside, wordStart], 'squat', none)

    // then
    expect(ids(ranked)).toEqual(['wordStart', 'inside'])
  })

  it('should_matchTheBenchPressByTokens_when_nameHasWordsBetween', () => {
    // given
    const bench = exercise({ id: 'bench', name: 'Barbell Bench Press - Medium Grip' })

    // when
    const ranked = rankExercises([bench], 'bench press', none)

    // then: a token match is still ranked, not dropped
    expect(ids(ranked)).toEqual(['bench'])
  })

  it('should_rankAUsedExerciseFirst_when_itSharesATierWithAShorterName', () => {
    // given: same tier (word start), the used one has the longer name
    const short = exercise({ id: 'short', name: 'Goblet Squat' })
    const used = exercise({ id: 'used', name: 'Barbell Full Squat' })

    // when
    const ranked = rankExercises([short, used], 'squat', new Map([['used', 1]]))

    // then
    expect(ids(ranked)).toEqual(['used', 'short'])
  })

  it('should_notLetUsageBeatATier_when_theUsedExerciseMatchesWorse', () => {
    // given: exact match first, then used match even when its tier is worse than an unused prefix match
    const exactName = exercise({ id: 'exact', name: 'Squat' })
    const unusedPrefix = exercise({ id: 'unused', name: 'Squat Jump' })
    const used = exercise({ id: 'used', name: 'Bodysquat' })

    // when
    const ranked = rankExercises([unusedPrefix, used, exactName], 'squat', new Map([['used', 1]]))

    // then
    expect(ids(ranked)).toEqual(['exact', 'used', 'unused'])
  })

  it('should_rankUsedBarbellSquatAfterExactMatchAndBeforeUnusedPrefixMatches_when_searchingSquat', () => {
    // given: an exact match, unused prefix matches ("Squat …") and a logged word-start match
    const exact = exercise({ id: 'exact', name: 'Squat' })
    const prefixA = exercise({ id: 'prefix-a', name: 'Squat Hold' })
    const prefixB = exercise({ id: 'prefix-b', name: 'Squat Jump' })
    const barbell = exercise({ id: 'barbell', name: 'Barbell Squat' })
    const front = exercise({ id: 'front', name: 'Front Squat' })

    // when
    const ranked = rankExercises([prefixB, front, barbell, prefixA, exact], 'squat', new Map([['barbell', 3]]))

    // then: exact first, then logged matches, then never-used matches by tier and length
    expect(ids(ranked)).toEqual(['exact', 'barbell', 'prefix-a', 'prefix-b', 'front'])
  })

  it('should_orderUsedMatchesByUseCountThenTierThenLength_when_searching', () => {
    // given: three logged matches with different session counts and tiers
    const oncePrefix = exercise({ id: 'once-prefix', name: 'Squat Jump' })
    const thriceWordStart = exercise({ id: 'thrice-word', name: 'Barbell Squat' })
    const thriceSubstring = exercise({ id: 'thrice-sub', name: 'Bodysquat' })

    // when
    const ranked = rankExercises(
      [oncePrefix, thriceSubstring, thriceWordStart],
      'squat',
      new Map([['once-prefix', 1], ['thrice-word', 3], ['thrice-sub', 3]]),
    )

    // then: most used first, ties broken by match tier
    expect(ids(ranked)).toEqual(['thrice-word', 'thrice-sub', 'once-prefix'])
  })

  it('should_sortAToZ_when_tierUsageAndLengthTie', () => {
    // given
    const b = exercise({ id: 'b', name: 'Box Squat' })
    const a = exercise({ id: 'a', name: 'Ace Squat' })

    // when
    const ranked = rankExercises([b, a], 'squat', none)

    // then
    expect(ids(ranked)).toEqual(['a', 'b'])
  })

  it('should_keepTodaysOrder_when_theQueryIsBlank', () => {
    // given
    const input = [MINE, CURL, SQUAT]

    // when
    const ranked = rankExercises(input, '  ', new Map([['a', 1]]))

    // then
    expect(ids(ranked)).toEqual(['c', 'b', 'a'])
  })

  it('should_notMutateItsInput_when_itRanks', () => {
    // given
    const input = [exercise({ id: 'full', name: 'Barbell Full Squat' }), exercise({ id: 'plain', name: 'Barbell Squat' })]

    // when
    rankExercises(input, 'squat', none)

    // then
    expect(ids(input)).toEqual(['full', 'plain'])
  })
})


it('should_rankStaleNonmatchesLast_when_theQueryChangesBeforeTheReadResolves', () => {
  // given: a previous query left unrelated rows in the live query result
  const stale = exercise({ id: 'stale', name: 'Bench press' })
  const matching = exercise({ id: 'match', name: 'Squat' })
  // when / then
  expect(rankExercises([stale, matching], 'squat', new Map([['stale', 1]]))).toEqual([matching, stale])
})
