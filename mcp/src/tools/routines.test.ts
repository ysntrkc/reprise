import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerRoutineTools } from './routines.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'

const setup = (respond?: (url: string) => Response) => harness(registerRoutineTools, respond)

describe('routine tools', () => {
  it('should_listBothTools_when_registered', async () => {
    // Given
    const { client } = await setup()
    // When
    const { tools } = await client.listTools()
    // Then
    expect(tools.map((t) => t.name).sort()).toEqual(['get_routine', 'list_routines'])
  })

  it('should_encodeIncludeArchivedAsBoolean_when_listing', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({ name: 'list_routines', arguments: { includeArchived: false, cursor: 'c', limit: 50 } })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/routines')
    expect(Object.fromEntries(url.searchParams)).toEqual({ includeArchived: 'false', cursor: 'c', limit: '50' })
  })

  it('should_returnCueAndEmptyText_when_pageStates', async () => {
    // Given
    const more = { items: [{ id: ID, name: 'Push', archived: false, exerciseCount: 4 }], nextCursor: 'R77', hasMore: true }
    const first = await setup(() => new Response(JSON.stringify(more), { status: 200 }))
    const empty = await setup()
    // When
    const a = await first.client.callTool({ name: 'list_routines', arguments: {} })
    const b = await empty.client.callTool({ name: 'list_routines', arguments: {} })
    // Then
    expect(textOf(a)).toContain('R77')
    expect(textOf(b).length).toBeGreaterThan(0)
    expect(b.isError).not.toBe(true)
  })

  it('should_rejectBeforeFetch_when_routineInputInvalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    const calls: [string, Record<string, unknown>][] = [
      ['list_routines', { includeArchived: 'true' }],
      ['list_routines', { limit: 51 }],
      ['get_routine', { id: 'x' }],
      ['get_routine', {}],
    ]
    for (const [name, args] of calls) {
      // When
      const failed = await rejected(client, name, args)
      // Then
      expect(failed).toBe(true)
    }
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_requestDetailPath_when_gettingRoutine', async () => {
    // Given
    const { client, requested } = await setup(() =>
      new Response(
        JSON.stringify({
          id: ID,
          name: 'Pull',
          version: 2,
          archived: false,
          exercises: [{ exerciseId: '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a01', customName: 'Deadlift', kind: 'STRENGTH' }],
        }),
        { status: 200 },
      ),
    )
    // When
    const result = await client.callTool({ name: 'get_routine', arguments: { id: ID } })
    // Then
    expect(requested()).toEqual([`http://localhost:8080/api/v1/routines/${ID}`])
    expect(textOf(result)).toContain('Pull')
    expect(textOf(result)).toContain('version 2')
    expect(textOf(result)).toContain('#1 Deadlift')
  })

  it('should_formatPerSetRepsAndWeights_when_gettingRoutineWithVariedTargets', async () => {
    // Given
    const { client } = await setup(() =>
      new Response(
        JSON.stringify({
          id: ID,
          name: 'Lower B',
          version: 3,
          archived: false,
          exercises: [{
            exerciseId: '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a01',
            customName: 'Squat',
            kind: 'STRENGTH',
            targetSets: 3,
            targetSetReps: ['12', '10', '8'],
            targetSetWeightsKg: [60, null, 80],
          }],
        }),
        { status: 200 },
      ),
    )
    // When
    const result = await client.callTool({ name: 'get_routine', arguments: { id: ID } })
    // Then
    expect(textOf(result)).toContain('#1 Squat')
    expect(textOf(result)).toContain('target: 12 / 10 / 8')
    expect(textOf(result)).toContain('start: 60 / – / 80 kg')
  })


  it('should_returnScopedToolError_when_apiRefuses', async () => {
    // Given
    const { client } = await setup(() => new Response(JSON.stringify({ status: 403 }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'list_routines', arguments: {} })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('routines:read')
  })
})
