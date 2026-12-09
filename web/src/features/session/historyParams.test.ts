import { describe, expect, it } from 'vitest'
import { EMPTY_CRITERIA, type SessionCriteria } from './history'
import { criteriaFromParams, paramsFromCriteria } from './historyParams'

const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000a1'
const EXERCISE_ID = '018f0000-0000-7000-8000-0000000000b1'
const PLACE_ID = '018f0000-0000-7000-8000-0000000000c1'

describe('criteriaFromParams', () => {
  it('should_returnEmptyCriteria_when_theQueryStringIsEmpty', () => {
    // given / when / then
    expect(criteriaFromParams(new URLSearchParams())).toEqual(EMPTY_CRITERIA)
  })

  it('should_readEveryDimension_when_allArePresent', () => {
    // given
    const params = new URLSearchParams({
      from: '2026-01-01',
      to: '2026-12-31',
      placeId: PLACE_ID,
      routineId: ROUTINE_ID,
      exerciseId: EXERCISE_ID,
    })

    // when / then
    expect(criteriaFromParams(params)).toEqual({
      from: '2026-01-01',
      to: '2026-12-31',
      placeId: PLACE_ID,
      routineId: ROUTINE_ID,
      exercise: { kind: 'catalogue', exerciseId: EXERCISE_ID },
    } satisfies SessionCriteria)
  })

  it('should_readAByNameFilter_when_customNameIsPresent', () => {
    // given: the client-only parameter — no server route accepts it (spec §4)
    const params = new URLSearchParams({ customName: 'Farmer Carry' })

    // when / then
    expect(criteriaFromParams(params).exercise).toEqual({ kind: 'custom', customName: 'Farmer Carry' })
  })

  it('should_preferTheCatalogueId_when_bothExerciseParamsArePresent', () => {
    // given: a hand-edited URL can carry both; one filter must win deterministically
    const params = new URLSearchParams({ exerciseId: EXERCISE_ID, customName: 'Squat' })

    // when / then
    expect(criteriaFromParams(params).exercise).toEqual({ kind: 'catalogue', exerciseId: EXERCISE_ID })
  })

  it('should_readAPlaceId_when_theParamIsAUuid', () => {
    // given: the RULING renames the parameter to placeId and validates by shape, matching
    // routineId on the line below rather than looking the id up against owned places
    const params = new URLSearchParams({ placeId: '0199aa00-0000-7000-8000-000000000001' })

    // when / then
    expect(criteriaFromParams(params).placeId).toBe('0199aa00-0000-7000-8000-000000000001')
  })

  it('should_lowercaseAPlaceId_when_theUrlCarriesItUppercase', () => {
    // Mirrored ids are lowercase and `filterSessions` compares with `!==`, so an uppercase
    // bookmark would filter to nothing rather than to its sessions. The sibling `routineId` on
    // the next line has had this test since it was written; this one was copied without it.
    const upper = '018F0000-0000-7000-8000-0000000000D5'
    expect(criteriaFromParams(new URLSearchParams({ placeId: upper })).placeId).toBe(upper.toLowerCase())
  })

  it('should_ignoreAPlaceIdThatIsNotAUuid_when_theUrlWasHandEdited', () => {
    // given: a URL is user-editable input, so this is a system boundary
    const params = new URLSearchParams({ placeId: 'BANANA' })

    // when / then: the dimension is left unconstrained, never thrown and never a blank screen
    expect(criteriaFromParams(params).placeId).toBeNull()
  })

  it('should_acceptAWellFormedIdTheUserDoesNotOwn_when_readingParams', () => {
    // given: deliberate — criteriaFromParams is synchronous and pure, and routineId on the line
    // below has never been checked against owned routines either. A stranger's id filters to an
    // empty list, exactly like ?routineId=<stranger> already does. Resolving ids to names is the
    // screen's job, not this function's.
    const stranger = '0199aa00-0000-7000-8000-0000000000ff'

    // when / then
    expect(criteriaFromParams(new URLSearchParams({ placeId: stranger })).placeId).toBe(stranger)
  })

  it('should_ignoreAMalformedDate_when_theUrlWasHandEdited', () => {
    // given
    const params = new URLSearchParams({ from: 'yesterday', to: '2026-13-45x' })

    // when
    const criteria = criteriaFromParams(params)

    // then
    expect(criteria.from).toBeNull()
    expect(criteria.to).toBeNull()
  })

  it('should_ignoreANonUuidRoutineId_when_theUrlWasHandEdited', () => {
    // given / when / then
    expect(criteriaFromParams(new URLSearchParams({ routineId: 'nope' })).routineId).toBeNull()
  })

  it('should_ignoreANonUuidExerciseId_when_theUrlWasHandEdited', () => {
    // given: an invalid exerciseId must not win the catalogue/custom precedence by malformed value
    expect(criteriaFromParams(new URLSearchParams({ exerciseId: 'nope' })).exercise).toBeNull()
  })

  it('should_ignoreABlankCustomName_when_theParameterIsPresentButEmpty', () => {
    // given: `?customName=` is not a filter for exercises named ""
    expect(criteriaFromParams(new URLSearchParams({ customName: '   ' })).exercise).toBeNull()
  })

  it('should_normalizeAnUppercaseRoutineIdToLowercase_when_theUuidPassesValidation', () => {
    // given: UUIDs are generated lowercase, but the regex is case-insensitive;
    // a hand-edited or copy-pasted uppercase URL should match stored sessions
    const uppercaseRoutineId = ROUTINE_ID.toUpperCase()

    // when
    const criteria = criteriaFromParams(new URLSearchParams({ routineId: uppercaseRoutineId }))

    // then: the criteria carries the lowercased version so filterSessions can match via ===
    expect(criteria.routineId).toBe(ROUTINE_ID)
  })

  it('should_normalizeAnUppercaseExerciseIdToLowercase_when_theUuidPassesValidation', () => {
    // given: UUIDs are generated lowercase, but the regex is case-insensitive;
    // a hand-edited or copy-pasted uppercase URL should match stored sessions
    const uppercaseExerciseId = EXERCISE_ID.toUpperCase()

    // when
    const criteria = criteriaFromParams(new URLSearchParams({ exerciseId: uppercaseExerciseId }))

    // then: the criteria carries the lowercased version so filterSessions can match via ===
    expect(criteria.exercise).toEqual({ kind: 'catalogue', exerciseId: EXERCISE_ID })
  })
})

describe('paramsFromCriteria', () => {
  it('should_produceAnEmptyQueryString_when_nothingIsFiltered', () => {
    // given / when / then: an unfiltered list has a clean URL
    expect(paramsFromCriteria(EMPTY_CRITERIA).toString()).toBe('')
  })

  it('should_omitOnlyTheUnsetDimensions_when_someAreSet', () => {
    // given / when
    const params = paramsFromCriteria({ ...EMPTY_CRITERIA, placeId: PLACE_ID, from: '2026-01-01' })

    // then
    expect(params.get('placeId')).toBe(PLACE_ID)
    expect(params.get('from')).toBe('2026-01-01')
    expect(params.has('to')).toBe(false)
    expect(params.has('routineId')).toBe(false)
  })

  it('should_writeCustomName_when_theFilterIsByName', () => {
    // given / when
    const params = paramsFromCriteria({
      ...EMPTY_CRITERIA,
      exercise: { kind: 'custom', customName: 'Farmer Carry' },
    })

    // then
    expect(params.get('customName')).toBe('Farmer Carry')
    expect(params.has('exerciseId')).toBe(false)
  })

  it('should_surviveARoundTrip_when_everyDimensionIsSet', () => {
    // given
    const criteria: SessionCriteria = {
      from: '2026-01-01',
      to: '2026-12-31',
      placeId: PLACE_ID,
      routineId: ROUTINE_ID,
      exercise: { kind: 'catalogue', exerciseId: EXERCISE_ID },
    }

    // when / then: this is what makes the back button restore filters
    expect(criteriaFromParams(paramsFromCriteria(criteria))).toEqual(criteria)
  })
})
