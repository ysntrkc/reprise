import { describe, expect, it } from 'vitest'
import { RepriseClient } from '../client/RepriseClient.js'
import { setup } from '../testing/harness.js'
import { chooseText, fold, ResolveFailure, resolveExerciseEntries, resolveExerciseName, resolvePlace, resolvePlaceName } from './resolve.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const ID2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
const page = (items: { id: string; name: string; equipment?: string }[], hasMore = false, nextCursor?: string) =>
  json({ items, hasMore, nextCursor })

function api(respond: (url: string) => Response) {
  const calls: { url: string; method: string | undefined }[] = []
  const client = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', (url, init) => {
    const u = url instanceof Request ? url.url : url.toString()
    calls.push({ url: u, method: init?.method })
    return Promise.resolve(respond(u))
  })
  return { client, calls, urls: () => calls.map((c) => c.url) }
}

const cursorNumber = (u: string) => Number(new URL(u).searchParams.get('cursor')?.slice(1) ?? '0') + 1

describe('resolveExerciseName', () => {
  it('should_returnIdAndDisplayName_when_singleExactMatch', async () => {
    // Given
    const { client } = api(() => page([{ id: ID, name: 'Bench Press' }, { id: ID2, name: 'Bench Press Close Grip' }]))
    // When
    const result = await resolveExerciseName(client, '  bench PRESS ')
    // Then
    expect(result).toEqual({ kind: 'unique', id: ID, name: 'Bench Press' })
  })

  it('should_followCursors_and_stopAtFivePages_when_searchKeepsHavingMore', async () => {
    // Given
    const { client, urls } = api((u) => page([{ id: ID2, name: 'Other' }], true, `c${cursorNumber(u)}`))
    // When
    const result = await resolveExerciseName(client, 'Wanted')
    // Then
    expect(urls()).toHaveLength(5)
    expect(new URL(urls()[1] ?? '').searchParams.get('cursor')).toBe('c1')
    expect(result.kind).toBe('choose')
  })

  it('should_notClaimUniqueness_when_singleMatchButFifthPageHasMore', async () => {
    // Given
    let n = 0
    const { client, urls } = api(() => {
      n += 1
      return page(n === 2 ? [{ id: ID, name: 'Row' }] : [], true, `c${n}`)
    })
    // When
    const result = await resolveExerciseName(client, 'Row')
    // Then
    expect(urls()).toHaveLength(5)
    expect(result.kind).toBe('choose')
    expect(result.kind === 'choose' && result.text).toContain(ID)
    expect(result.kind === 'choose' && result.text).toContain('only exercise')
  })

  it('should_beUnique_when_matchOnFifthPageAndSearchExhausted', async () => {
    // Given
    let n = 0
    const { client, urls } = api(() => {
      n += 1
      return n === 5 ? page([{ id: ID, name: 'Row' }], false) : page([], true, `c${n}`)
    })
    // When
    const result = await resolveExerciseName(client, 'row')
    // Then
    expect(urls()).toHaveLength(5)
    expect(result).toEqual({ kind: 'unique', id: ID, name: 'Row' })
  })

  it('should_limitClosestCandidatesToTen_when_noExactMatch', async () => {
    // Given
    const items = Array.from({ length: 15 }, (_, i) => ({ id: `id-${i}`, name: `Near ${i}` }))
    const { client } = api(() => page(items))
    // When
    const result = await resolveExerciseName(client, 'Far')
    // Then
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toContain('Near 9')
    expect(text).not.toContain('Near 10')
  })

  it('should_listEveryCandidateWithId_when_severalExactMatches', async () => {
    // Given
    const { client } = api(() => page([{ id: ID, name: 'Squat', equipment: 'barbell' }, { id: ID2, name: 'squat' }]))
    // When
    const result = await resolveExerciseName(client, 'Squat')
    // Then
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toContain('Several exercises')
    expect(text).toContain(ID)
    expect(text).toContain(ID2)
    expect(text).toContain('barbell')
  })

  it('should_sayNoneFound_when_searchIsEmpty', async () => {
    // Given
    const { client } = api(() => page([]))
    // When
    const result = await resolveExerciseName(client, 'Nothing')
    // Then
    expect(result.kind === 'choose' && result.text.toLowerCase()).toContain('no exercises')
  })
})

describe('resolvePlaceName', () => {
  const place = (id: string, name: string) => ({ id, name, archived: false, mode: 'INFERRED', equipment: [], version: 1 })

  it('should_returnIdAndDisplayName_when_oneExactMatchIgnoringCaseAndSpaces', async () => {
    // Given
    const { client, calls } = api(() => json([place(ID, 'Home Gym'), place(ID2, 'Home Gym Annex')]))
    // When
    const result = await resolvePlaceName(client, '  home GYM ')
    // Then
    expect(result).toEqual({ kind: 'unique', id: ID, name: 'Home Gym' })
    expect(calls).toHaveLength(1)
    expect(new URL(calls[0]?.url ?? '').pathname).toBe('/api/v1/places')
    expect(new URL(calls[0]?.url ?? '').search).toBe('')
    expect(calls[0]?.method).toBe('GET')
  })

  it('should_listCallersPlaceNames_when_noPlaceMatches', async () => {
    // Given
    const { client, calls } = api(() => json([place(ID, 'Home Gym'), place(ID2, 'Office')]))
    // When
    const result = await resolvePlaceName(client, 'Garage')
    // Then
    expect(result.kind).toBe('choose')
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toContain('"Garage"')
    expect(text).toContain('Home Gym')
    expect(text).toContain('Office')
    expect(text).toContain('placeId')
    expect(calls).toHaveLength(1)
  })

  it('should_sayThereAreNoPlaces_when_callerHasNone', async () => {
    // Given
    const { client } = api(() => json([]))
    // When
    const result = await resolvePlaceName(client, 'Garage')
    // Then
    expect(result.kind).toBe('choose')
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toMatch(/no places/i)
    expect(text).toContain('Reprise app')
  })

  it('should_listEachCandidateWithIdAndAskForPlaceId_when_severalMatch', async () => {
    // Given
    const { client, calls } = api(() => json([place(ID, 'Gym'), place(ID2, 'gym '), place('0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5d', 'Other')]))
    // When
    const result = await resolvePlaceName(client, 'GYM')
    // Then
    expect(result.kind).toBe('choose')
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toContain(ID)
    expect(text).toContain(ID2)
    expect(text).not.toContain('Other')
    expect(text).toContain('placeId')
    expect(calls).toHaveLength(1)
  })

  it('should_offerOnlyReturnedActivePlaces_when_serverHidesArchivedOnes', async () => {
    // Given the server list is already active-only, so an archived "Old Gym" never appears
    const { client } = api(() => json([place(ID, 'Home Gym')]))
    // When
    const result = await resolvePlaceName(client, 'Old Gym')
    // Then
    const text = result.kind === 'choose' ? result.text : ''
    expect(text).toContain('Home Gym')
    expect(text).toContain('"Old Gym"')
  })

  it('should_tolerateUnnamedRows_when_serverOmitsFields', async () => {
    // Given
    const { client } = api(() => json([{ id: ID }, { name: 'No Id' }, place(ID2, 'Home')]))
    // When
    const result = await resolvePlaceName(client, 'Nope')
    // Then
    expect(result.kind).toBe('choose')
  })

  it('should_propagateTheFailure_when_placesRequestFails', async () => {
    // Given
    const { client } = api(() => json({ code: 'INSUFFICIENT_SCOPE' }, 403))
    // When / Then
    await expect(resolvePlaceName(client, 'Home')).rejects.toMatchObject({ kind: 'http', status: 403 })
  })
})

describe('test harness', () => {
  it('should_recordPostMethodHeadersAndBody_and_keepGetUrlsInRequested', async () => {
    // Given
    const seen: (RequestInit | undefined)[] = []
    const { client, requested, posts, fetchFn } = await setup(
      (server, apiClient) => {
        server.registerTool('probe', { description: 'probe' }, async () => {
          await apiClient.get('/places')
          await apiClient.post('/body-measurements', { id: ID }, { ifMatch: 4, query: { dryRun: true } })
          return { content: [{ type: 'text', text: 'ok' }] }
        })
      },
      (_url, init) => {
        seen.push(init)
        return json({})
      },
    )
    // When
    await client.callTool({ name: 'probe', arguments: {} })
    // Then
    expect(fetchFn).toHaveBeenCalledTimes(2)
    expect(requested()).toEqual(['http://localhost:8080/api/v1/places', 'http://localhost:8080/api/v1/body-measurements?dryRun=true'])
    expect(seen.map((i) => i?.method)).toEqual(['GET', 'POST'])
    const recorded = posts()
    expect(recorded).toHaveLength(1)
    expect(recorded[0]?.method).toBe('POST')
    expect(recorded[0]?.url).toBe('http://localhost:8080/api/v1/body-measurements?dryRun=true')
    expect(recorded[0]?.body).toEqual({ id: ID })
    expect(recorded[0]?.headers['if-match']).toBe('4')
    expect(recorded[0]?.headers['content-type']).toBe('application/json')
    expect(recorded[0]?.headers['authorization']).toBe('Bearer tok')
  })
})

describe('resolveExerciseEntries', () => {
  it('should_passAnIdThroughWithoutARequest_when_entryHasExerciseId', async () => {
    // Given
    const { client, calls } = api(() => page([]))
    // When
    const result = await resolveExerciseEntries(client, [{ exerciseId: ID }])
    // Then
    expect(result).toEqual({ ids: [ID], names: [undefined] })
    expect(calls).toHaveLength(0)
  })

  it('should_lookUpARepeatedNameOnce_when_twoEntriesShareIt', async () => {
    // Given
    const { client, calls } = api(() => page([{ id: ID, name: 'Bench Press' }]))
    // When
    const result = await resolveExerciseEntries(client, [{ exerciseName: 'Bench Press' }, { exerciseName: ' bench press ' }])
    // Then
    expect(result).toEqual({ ids: [ID, ID], names: ['Bench Press', 'Bench Press'] })
    expect(calls).toHaveLength(1)
  })

  it('should_returnEveryCandidateText_when_twoNamesAreAmbiguous', async () => {
    // Given
    const { client } = api((u) => {
      const q = new URL(u).searchParams.get('q')
      return page([{ id: ID, name: q ?? '' }, { id: ID2, name: q ?? '' }])
    })
    // When
    const result = await resolveExerciseEntries(client, [{ exerciseName: 'Row' }, { exerciseName: 'Curl' }])
    // Then
    const choose = (result as { choose: string[] }).choose
    expect(choose).toHaveLength(2)
    expect(choose[0]).toContain('Several exercises are named "Row"')
    expect(choose[1]).toContain('Several exercises are named "Curl"')
  })
})

describe('fold', () => {
  it('should_trimAndLowerCase_when_comparingNames', () => {
    // Given / When / Then
    expect(fold('  Bench PRESS ')).toBe('bench press')
    expect(fold(undefined)).toBe('')
    expect(fold(null)).toBe('')
  })
})

describe('resolvePlace', () => {
  it('should_passAnIdThroughWithoutARequest_when_onlyPlaceIdIsGiven', async () => {
    // Given
    const { client, calls } = api(() => json([]))
    // When / Then
    expect(await resolvePlace(client, undefined, ID)).toEqual({ id: ID })
    expect(await resolvePlace(client, undefined, null)).toBeUndefined()
    expect(await resolvePlace(client)).toBeUndefined()
    expect(calls).toHaveLength(0)
  })

  it('should_returnIdAndName_when_theNameMatchesOnePlace', async () => {
    // Given
    const { client } = api(() => json([{ id: ID, name: 'Home Gym' }]))
    // When / Then
    expect(await resolvePlace(client, 'home gym')).toEqual({ id: ID, name: 'Home Gym' })
  })

  it('should_returnCandidateText_when_theNameNeedsChoosing', async () => {
    // Given
    const { client } = api(() => json([{ id: ID, name: 'Gym' }, { id: ID2, name: 'Gym' }]))
    // When
    const result = await resolvePlace(client, 'Gym')
    // Then
    expect(result).toContain('Several places are named "Gym"')
  })

  it('should_carryThePlacesScope_when_theLookupFails', async () => {
    // Given
    const { client } = api(() => json({}, 403))
    // When
    const failure = await resolvePlace(client, 'Gym').catch((e: unknown) => e)
    // Then
    expect(failure).toBeInstanceOf(ResolveFailure)
    expect((failure as ResolveFailure).scope).toBe('places:read')
  })
})

describe('chooseText', () => {
  it('should_joinExerciseThenPlaceCandidatesAndTheTail_when_bothNeedChoosing', () => {
    // Given / When
    const text = chooseText({ choose: ['A', 'B'] }, 'P', 'Nothing was changed.')
    // Then
    expect(text).toBe('A\n\nB\n\nP\nNothing was changed.')
  })

  it('should_leaveOutWhatResolved_when_onlyOneSideNeedsChoosing', () => {
    // Given / When / Then
    expect(chooseText({ ids: [ID], names: ['Row'] }, 'P', 'T')).toBe('P\nT')
    expect(chooseText({ choose: ['A'] }, { id: ID }, 'T')).toBe('A\nT')
    expect(chooseText({ choose: ['A'] }, undefined, 'T')).toBe('A\nT')
  })
})
