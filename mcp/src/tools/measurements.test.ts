import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerMeasurementTools } from './measurements.js'

const setup = (respond?: (url: string) => Response) => harness(registerMeasurementTools, respond)
const rejectedList = (client: Parameters<typeof rejected>[0], args: Record<string, unknown>) => rejected(client, 'list_body_measurements', args)

describe('measurement tools', () => {
  it('should_registerOnlyListTool_when_registered', async () => {
    // Given
    const { client } = await setup()
    // When
    const { tools } = await client.listTools()
    // Then
    expect(tools.map((t) => t.name)).toEqual(['list_body_measurements'])
  })

  it('should_sendRangeCursorAndLimit_when_listing', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({ name: 'list_body_measurements', arguments: { from: '2026-01-01', to: '2026-03-01', cursor: 'm1', limit: 50 } })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/body-measurements')
    expect(Object.fromEntries(url.searchParams)).toEqual({ from: '2026-01-01', to: '2026-03-01', cursor: 'm1', limit: '50' })
  })

  it('should_returnCueAndEmptyText_when_pageStates', async () => {
    // Given
    const more = { items: [{ id: 'x', measuredOn: '2026-01-02', weightKg: 80 }], nextCursor: 'M55', hasMore: true }
    const first = await setup(() => new Response(JSON.stringify(more), { status: 200 }))
    const empty = await setup()
    // When
    const a = await first.client.callTool({ name: 'list_body_measurements', arguments: {} })
    const b = await empty.client.callTool({ name: 'list_body_measurements', arguments: {} })
    // Then
    expect(textOf(a)).toContain('M55')
    expect(textOf(b).length).toBeGreaterThan(0)
  })

  it('should_rejectBeforeFetch_when_inputInvalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    for (const args of [{ from: 'yesterday' }, { to: '2026-02-30' }, { limit: 51 }, { limit: 0 }]) {
      // When
      const failed = await rejectedList(client, args)
      // Then
      expect(failed).toBe(true)
    }
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_returnScopedToolError_when_apiRefuses', async () => {
    // Given
    const { client } = await setup(() => new Response(JSON.stringify({ status: 403 }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'list_body_measurements', arguments: {} })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('measurements:read')
  })
})
