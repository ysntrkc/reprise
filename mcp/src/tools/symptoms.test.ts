import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerListSymptoms } from './symptoms.js'

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })
const ENTRY = { id: 'e1', occurredOn: '2026-10-05', bodyRegion: 'KNEE_LEFT', severity: 4 }

const setup = (respond: (url: string) => Response = (url) => (url.includes('/symptom-issues') ? json({ items: [], hasMore: false }) : json({ items: [ENTRY], hasMore: false }))) =>
  harness((server, client) => { registerListSymptoms(server, client, () => '2026-10-04') }, respond)

describe('list_symptoms', () => {
  it('should_boundOnlyFromToTheLast30UtcDays_when_noRangeIsGiven', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    const result = await client.callTool({ name: 'list_symptoms', arguments: {} })
    // Then: no upper bound, so an entry dated tomorrow in UTC (legal up to UTC+14) still shows
    const [entriesUrl, issuesUrl] = requested()
    expect(new URL(entriesUrl ?? '').searchParams.get('from')).toBe('2026-09-05')
    expect(new URL(entriesUrl ?? '').searchParams.has('to')).toBe(false)
    expect(issuesUrl).toBe('http://localhost:8080/api/v1/symptom-issues?limit=200')
    expect(textOf(result)).toContain('2026-10-05 KNEE_LEFT severity 4 (id e1)')
  })

  it('should_passTheGivenRangeAndCursorUnchanged_when_continuing', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({ name: 'list_symptoms', arguments: { to: '2026-09-30', cursor: 'abc' } })
    // Then: only `to` was given, so no default `from` is invented
    const params = new URL(requested()[0] ?? '').searchParams
    expect(params.has('from')).toBe(false)
    expect(params.get('to')).toBe('2026-09-30')
    expect(params.get('cursor')).toBe('abc')
  })

  it('should_refuseAnUnknownKey_when_called', async () => {
    // Given
    const { client } = await setup()
    // When / Then
    expect(await rejected(client, 'list_symptoms', { region: 'KNEE_LEFT' })).toBe(true)
  })

  it('should_nameTheScope_when_theTokenLacksIt', async () => {
    // Given
    const { client } = await setup(() => json({ code: 'INSUFFICIENT_SCOPE', status: 403 }, 403))
    // When
    const result = await client.callTool({ name: 'list_symptoms', arguments: {} })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('symptoms:read')
  })

  it('should_passBodyRegionAndMinSeverityAndDefaultFrom_when_filtersAreGiven', async () => {
    // Given
    const { client, requested } = await setup()
    // When
    await client.callTool({ name: 'list_symptoms', arguments: { bodyRegion: 'KNEE_LEFT', minSeverity: 5 } })
    // Then
    const [entriesUrl] = requested()
    const url = new URL(entriesUrl ?? '')
    expect(url.searchParams.get('from')).toBe('2026-09-05')
    expect(url.searchParams.get('bodyRegion')).toBe('KNEE_LEFT')
    expect(url.searchParams.get('minSeverity')).toBe('5')
  })

  it('should_rejectUnknownRegionOrOutOfRangeSeverityBeforeRequest_when_invalid', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When / Then
    expect(await rejected(client, 'list_symptoms', { bodyRegion: 'UNKNOWN_REGION' })).toBe(true)
    expect(await rejected(client, 'list_symptoms', { minSeverity: 11 })).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})
