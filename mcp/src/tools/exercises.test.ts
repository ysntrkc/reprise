import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerExerciseTools } from './exercises.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'

const setup = (respond?: (url: string) => Response) => harness(registerExerciseTools, respond)

describe('exercise tools', () => {
  it('should_listBothTools_when_registered', async () => {
    // Given
    const { client } = await setup()
    // When
    const { tools } = await client.listTools()
    // Then
    expect(tools.map((t) => t.name).sort()).toEqual(['get_exercise', 'search_exercises'])
  })

  it('should_sendRestQueryNames_when_searching', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({
      name: 'search_exercises',
      arguments: { q: 'bench', equipment: 'barbell', muscle: 'chest', category: 'strength', level: 'beginner', ownedOnly: true, cursor: 'abc', limit: 50 },
    })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/exercises')
    expect(Object.fromEntries(url.searchParams)).toEqual({
      q: 'bench', equipment: 'barbell', muscle: 'chest', category: 'strength', level: 'beginner', ownedOnly: 'true', cursor: 'abc', limit: '50',
    })
  })

  it('should_sendNoQuery_when_searchHasNoInput', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    const result = await client.callTool({ name: 'search_exercises', arguments: {} })
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/exercises'])
    expect(result.isError).not.toBe(true)
  })

  it('should_returnReusableCursor_when_pageHasMore', async () => {
    // Given
    const body = { items: [{ id: ID, name: 'Bench Press' }], nextCursor: 'CUR123', hasMore: true }
    const { client } = await setup(() => new Response(JSON.stringify(body), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'search_exercises', arguments: { q: 'bench' } })
    // Then
    expect(textOf(result)).toContain('Bench Press')
    expect(textOf(result)).toContain('CUR123')
  })

  it('should_rejectBeforeFetch_when_searchInputInvalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    const bad: Record<string, unknown>[] = [{ q: '' }, { q: 'x'.repeat(101) }, { limit: 51 }, { limit: 0 }, { ownedOnly: 'yes' }]
    for (const args of bad) {
      // When
      const failed = await rejected(client, 'search_exercises', args)
      // Then
      expect(failed).toBe(true)
    }
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_requestDetailPath_when_gettingExercise', async () => {
    // Given
    const { client, requested } = await setup(() => new Response(JSON.stringify({ id: ID, name: 'Squat' }), { status: 200 }))
    // When
    const result = await client.callTool({ name: 'get_exercise', arguments: { id: ID } })
    // Then
    expect(requested()).toEqual([`http://localhost:8080/api/v1/exercises/${ID}`])
    expect(textOf(result)).toContain('Squat')
  })

  it('should_rejectBeforeFetch_when_exerciseIdNotUuid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const failed = await rejected(client, 'get_exercise', { id: '../secret' })
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_returnScopedToolError_when_apiRefuses', async () => {
    // Given
    const { client } = await setup(() => new Response(JSON.stringify({ status: 403 }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'get_exercise', arguments: { id: ID } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('exercises:read')
  })
})
