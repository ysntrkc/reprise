import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerSessionTools } from './sessions.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const ID2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'

const setup = (respond?: (url: string) => Response) => harness(registerSessionTools, respond)

describe('session tools', () => {
  it('should_listThreeTools_when_registered', async () => {
    // Given
    const { client } = await setup()
    // When
    const { tools } = await client.listTools()
    // Then
    expect(tools.map((t) => t.name).sort()).toEqual(['get_last_values', 'get_workout_session', 'list_workout_sessions'])
  })

  it('should_sendOnlyDeclaredQueryNames_when_listingSessions', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({
      name: 'list_workout_sessions',
      arguments: { from: '2026-01-01', to: '2026-02-28', status: 'COMPLETED', cursor: 'c1', limit: 50 },
    })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/workout-sessions')
    expect(Object.fromEntries(url.searchParams)).toEqual({ from: '2026-01-01', to: '2026-02-28', status: 'COMPLETED', cursor: 'c1', limit: '50' })
    expect(url.searchParams.has('placeId')).toBe(false)
  })

  describe('place filter', () => {
    const HOME = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d02'
    const OFFICE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d04'
    const OFFICE2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d05'
    const PLACES = [{ id: HOME, name: 'Home gym' }, { id: OFFICE, name: 'Office' }, { id: OFFICE2, name: 'Office' }]
    const PAGE = { items: [{ id: ID, performedOn: '2026-01-05', status: 'COMPLETED', exerciseCount: 3 }], hasMore: false }
    const api = (placesStatus = 200) => (url: string) =>
      new URL(url).pathname.endsWith('/places')
        ? new Response(JSON.stringify(placesStatus === 200 ? PLACES : { title: 'Forbidden' }), { status: placesStatus })
        : new Response(JSON.stringify(PAGE), { status: 200 })
    const withPlaces = (hasPlacesRead: boolean, respond = api()) => harness((server, c) => { registerSessionTools(server, c, hasPlacesRead) }, respond)
    const sessionUrls = (requested: () => string[]) => requested().filter((u) => new URL(u).pathname.endsWith('/workout-sessions'))

    it('should_listWithResolvedPlaceIdAndHeading_when_placeResolves', async () => {
      // Given
      const { client, requested } = await withPlaces(true)
      // When
      const result = await client.callTool({ name: 'list_workout_sessions', arguments: { place: 'home GYM', status: 'COMPLETED' } })
      // Then
      const url = new URL(sessionUrls(requested)[0] ?? '')
      expect(url.searchParams.get('placeId')).toBe(HOME)
      expect(url.searchParams.get('status')).toBe('COMPLETED')
      expect(url.searchParams.has('place')).toBe(false)
      expect(textOf(result).startsWith('Sessions at Home gym')).toBe(true)
    })

    it('should_sendNoSessionQuery_when_placeIsAmbiguous', async () => {
      // Given
      const { client, requested } = await withPlaces(true)
      // When
      const result = await client.callTool({ name: 'list_workout_sessions', arguments: { place: 'Office' } })
      // Then
      expect(textOf(result)).toContain('Several places are named "Office"')
      expect(sessionUrls(requested)).toEqual([])
    })

    it('should_sendNoSessionQuery_when_placeIsUnknown', async () => {
      // Given
      const { client, requested } = await withPlaces(true)
      // When
      const result = await client.callTool({ name: 'list_workout_sessions', arguments: { place: 'Moon base' } })
      // Then
      expect(textOf(result)).toContain('No place is named')
      expect(sessionUrls(requested)).toEqual([])
    })

    it('should_passPlaceIdThrough_when_given', async () => {
      // Given
      const { client, requested } = await withPlaces(false)
      // When
      await client.callTool({ name: 'list_workout_sessions', arguments: { placeId: HOME } })
      // Then
      expect(requested().length).toBe(1)
      expect(new URL(requested()[0] ?? '').searchParams.get('placeId')).toBe(HOME)
    })

    it('should_refuseBoth_when_placeAndPlaceIdGiven', async () => {
      // Given
      const { client, fetchFn } = await withPlaces(true)
      // When
      const failed = await rejected(client, 'list_workout_sessions', { place: 'Office', placeId: HOME })
      // Then
      expect(failed).toBe(true)
      expect(fetchFn).not.toHaveBeenCalled()
    })

    it('should_rejectPlace_when_tokenLacksPlacesRead', async () => {
      // Given
      const { client, fetchFn } = await withPlaces(false)
      // When
      const failed = await rejected(client, 'list_workout_sessions', { place: 'Home gym' })
      // Then
      expect(failed).toBe(true)
      expect(fetchFn).not.toHaveBeenCalled()
    })

    it('should_namePlacesScope_when_placesLookupIs403', async () => {
      // Given
      const { client, requested } = await withPlaces(true, api(403))
      // When
      const result = await client.callTool({ name: 'list_workout_sessions', arguments: { place: 'Home gym' } })
      // Then
      expect(textOf(result)).toContain('places:read')
      expect(sessionUrls(requested)).toEqual([])
    })
  })

  it('should_returnReusableCursor_when_sessionPageHasMore', async () => {
    // Given
    const body = { items: [{ id: ID, performedOn: '2026-01-05', status: 'COMPLETED', exerciseCount: 3 }], nextCursor: 'NEXT9', hasMore: true }
    const { client } = await setup(() => new Response(JSON.stringify(body), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'list_workout_sessions', arguments: {} })
    // Then
    expect(textOf(result)).toContain('2026-01-05')
    expect(textOf(result)).toContain('NEXT9')
  })

  it('should_rejectBeforeFetch_when_sessionListInputInvalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    const bad: Record<string, unknown>[] = [
      { from: '2026-13-01' }, { to: '2026-02-30' }, { from: '01/02/2026' }, { status: 'OPEN' }, { limit: 51 }, { limit: 1.5 },
    ]
    for (const args of bad) {
      // When
      const failed = await rejected(client, 'list_workout_sessions', args)
      // Then
      expect(failed).toBe(true)
    }
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_requestDetailPath_when_gettingSession', async () => {
    // Given
    const { client, requested } = await setup(() => new Response(JSON.stringify({ id: ID, performedOn: '2026-01-05', status: 'COMPLETED', exercises: [] }), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'get_workout_session', arguments: { id: ID } })
    // Then
    expect(requested()).toEqual([`http://localhost:8080/api/v1/workout-sessions/${ID}`])
    expect(result.isError).not.toBe(true)
  })

  it('should_rejectBeforeFetch_when_sessionIdNotUuid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const failed = await rejected(client, 'get_workout_session', { id: 'last-values' })
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_joinIdsOnceAndNameAbsentOnes_when_gettingLastValues', async () => {
    // Given
    const body = { items: [{ exerciseId: ID, sessionId: ID2, performedOn: '2026-01-05', sets: [] }] }
    const { client, requested } = await setup(() => new Response(JSON.stringify(body), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'get_last_values', arguments: { exerciseIds: [ID, ID2] } })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/workout-sessions/last-values')
    expect(url.searchParams.getAll('exerciseIds')).toEqual([`${ID},${ID2}`])
    expect(textOf(result)).toContain(`${ID2}: no visible completed history`)
  })

  it('should_matchCaseInsensitively_when_lastValueIdsAreUppercase', async () => {
    // Given: the server answers with lowercase ids whatever case it was sent
    const body = { items: [{ exerciseId: ID, sessionId: ID2, performedOn: '2026-01-05', sets: [] }] }
    const { client, requested } = await setup(() => new Response(JSON.stringify(body), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'get_last_values', arguments: { exerciseIds: [ID.toUpperCase()] } })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.searchParams.get('exerciseIds')).toBe(ID)
    expect(textOf(result)).toContain(`${ID}: last on 2026-01-05`)
    expect(textOf(result)).not.toContain('no visible completed history')
  })

  it('should_rejectBeforeFetch_when_lastValueIdsInvalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    const many = Array.from({ length: 201 }, (_, i) => `0197a1b2-c3d4-7e5f-8a9b-${String(i).padStart(12, '0')}`)
    const bad: Record<string, unknown>[] = [{ exerciseIds: [] }, { exerciseIds: [ID, ID] }, { exerciseIds: [ID, ID.toUpperCase()] }, { exerciseIds: many }, { exerciseIds: ['nope'] }, {}]
    for (const args of bad) {
      // When
      const failed = await rejected(client, 'get_last_values', args)
      // Then
      expect(failed).toBe(true)
    }
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_acceptTwoHundredIds_when_gettingLastValues', async () => {
    // Given
    const { client, requested } = await setup(() => new Response(JSON.stringify({ items: [] }), { status: 200 }))
    const ids = Array.from({ length: 200 }, (_, i) => `0197a1b2-c3d4-7e5f-8a9b-${String(i).padStart(12, '0')}`)
    // When
    const result = await client.callTool({ name: 'get_last_values', arguments: { exerciseIds: ids } })
    // Then
    expect(result.isError).not.toBe(true)
    expect(requested()).toHaveLength(1)
  })

  it('should_returnScopedToolError_when_sessionsApiRefuses', async () => {
    // Given
    const { client } = await setup(() => new Response(JSON.stringify({ status: 403 }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'get_last_values', arguments: { exerciseIds: [ID] } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('sessions:read')
  })
})
