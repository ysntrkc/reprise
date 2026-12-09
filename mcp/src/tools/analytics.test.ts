import { describe, expect, it } from 'vitest'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerAnalyticsTools, resolveSummaryRange } from './analytics.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'
const ID2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5c'

const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200 })
const page = (items: { id: string; name: string; equipment?: string }[], hasMore = false, nextCursor?: string) =>
  json({ items, hasMore, nextCursor })

const setupWith = (hasExercisesRead: boolean, respond?: (url: string) => Response) =>
  harness((server, api) => registerAnalyticsTools(server, api, hasExercisesRead), respond)

const progression = json({ exerciseId: ID, exerciseName: 'Bench Press', metric: 'TOP_SET_WEIGHT', unit: 'kg', points: [{ date: '2026-01-05', value: 100, changePercent: 2.5 }] })

/** Routes /analytics/* to progression, /exercises to the supplied pages by call number. */
function router(pages: Response[]) {
  let n = 0
  return (url: string) => (url.includes('/analytics/') ? progression.clone() : (pages[n++] ?? page([])))
}

describe('analytics tools without exercises:read', () => {
  it('should_advertiseOnlyExerciseIdAndRequireIt_when_scopeMissing', async () => {
    // Given
    const { client } = await setupWith(false)
    // When
    const { tools } = await client.listTools()
    // Then
    expect(tools.map((t) => t.name).sort()).toEqual(['get_personal_records', 'get_progression', 'get_training_summary'])
    const schema = tools.find((t) => t.name === 'get_progression')?.inputSchema as { properties: Record<string, unknown>; required: string[] }
    expect(Object.keys(schema.properties).sort()).toEqual(['exerciseId', 'from', 'metric', 'to'])
    expect([...schema.required].sort()).toEqual(['exerciseId', 'metric'])
  })

  it('should_rejectExerciseName_when_scopeMissing', async () => {
    // Given
    const { client, fetchFn } = await setupWith(false)
    // When
    const failed = await rejected(client, 'get_progression', { exerciseId: ID, exerciseName: 'Bench Press', metric: 'TOP_SET_WEIGHT' })
    const nameOnly = await rejected(client, 'get_progression', { exerciseName: 'Bench Press', metric: 'TOP_SET_WEIGHT' })
    // Then
    expect(failed).toBe(true)
    expect(nameOnly).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_sendOnlyDeclaredQueryNames_when_fetchingProgression', async () => {
    // Given
    const { client, requested } = await setupWith(false, () => progression.clone())
    // When
    const result = await client.callTool({
      name: 'get_progression',
      arguments: { exerciseId: ID, metric: 'EST_ONE_REP_MAX', from: '2026-01-01', to: '2026-02-01' },
    })
    // Then
    const url = new URL(requested()[0] ?? '')
    expect(url.pathname).toBe('/api/v1/analytics/progression')
    expect(Object.fromEntries(url.searchParams)).toEqual({ exerciseId: ID, metric: 'EST_ONE_REP_MAX', from: '2026-01-01', to: '2026-02-01' })
    expect(textOf(result)).toContain('100')
    expect(result.isError).not.toBe(true)
  })

  it.each([
    ['invalid metric', { exerciseId: ID, metric: 'BEST' }],
    ['missing metric', { exerciseId: ID }],
    ['missing id', { metric: 'TOTAL_VOLUME' }],
    ['bad uuid', { exerciseId: 'nope', metric: 'TOTAL_VOLUME' }],
    ['bad date', { exerciseId: ID, metric: 'TOTAL_VOLUME', from: '2026-02-30' }],
    ['bad date format', { exerciseId: ID, metric: 'TOTAL_VOLUME', to: '01/02/2026' }],
  ])('should_failValidationWithoutFetching_when_%s', async (_label, args) => {
    // Given
    const { client, fetchFn } = await setupWith(false)
    // When
    const failed = await rejected(client, 'get_progression', args)
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_showScopeHint_when_progressionIsForbidden', async () => {
    // Given
    const { client } = await setupWith(false, () => new Response(JSON.stringify({ code: 'INSUFFICIENT_SCOPE' }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseId: ID, metric: 'TOTAL_VOLUME' } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('analytics:read')
  })
})

describe('get_personal_records', () => {
  it('should_sendNoQuery_when_noExerciseGiven', async () => {
    // Given
    const { client, requested } = await setupWith(false, () => json({ items: [] }))
    // When
    const result = await client.callTool({ name: 'get_personal_records', arguments: {} })
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/analytics/personal-records'])
    expect(result.isError).not.toBe(true)
  })

  it('should_sendExerciseId_when_filtering', async () => {
    // Given
    const { client, requested } = await setupWith(true, () => json({ items: [] }))
    // When
    await client.callTool({ name: 'get_personal_records', arguments: { exerciseId: ID } })
    // Then
    expect(requested()).toEqual([`http://localhost:8080/api/v1/analytics/personal-records?exerciseId=${ID}`])
  })

  it('should_advertiseOnlyExerciseId_and_rejectOthers', async () => {
    // Given
    const { client, fetchFn } = await setupWith(true)
    // When
    const { tools } = await client.listTools()
    const schema = tools.find((t) => t.name === 'get_personal_records')?.inputSchema as { properties: Record<string, unknown> }
    // Then
    expect(Object.keys(schema.properties)).toEqual(['exerciseId'])
    expect(await rejected(client, 'get_personal_records', { exerciseId: 'x' })).toBe(true)
    expect(await rejected(client, 'get_personal_records', { exerciseName: 'Bench' })).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})

describe('get_progression with exercises:read', () => {
  it('should_advertiseBothOptionalInputs_when_scopePresent', async () => {
    // Given
    const { client } = await setupWith(true)
    // When
    const { tools } = await client.listTools()
    // Then
    const schema = tools.find((t) => t.name === 'get_progression')?.inputSchema as { properties: Record<string, unknown>; required: string[] }
    expect(Object.keys(schema.properties).sort()).toEqual(['exerciseId', 'exerciseName', 'from', 'metric', 'to'])
    expect(schema.required).toEqual(['metric'])
  })

  it.each([
    ['neither input', { metric: 'TOTAL_VOLUME' }],
    ['both inputs', { metric: 'TOTAL_VOLUME', exerciseId: ID, exerciseName: 'Bench Press' }],
    ['empty name', { metric: 'TOTAL_VOLUME', exerciseName: '' }],
    ['overlong name', { metric: 'TOTAL_VOLUME', exerciseName: 'x'.repeat(101) }],
  ])('should_failValidationWithoutFetching_when_%s', async (_label, args) => {
    // Given
    const { client, fetchFn } = await setupWith(true)
    // When
    const failed = await rejected(client, 'get_progression', args)
    // Then
    expect(failed).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_resolveNameToId_and_neverSendName_when_uniqueMatch', async () => {
    // Given
    const { client, requested } = await setupWith(true, router([page([{ id: ID, name: 'Bench Press' }, { id: ID2, name: 'Bench Press Close Grip' }])]))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseName: '  bench PRESS ', metric: 'TOP_SET_WEIGHT' } })
    // Then
    const [search, analytics] = requested().map((u) => new URL(u))
    expect(Object.fromEntries(search?.searchParams ?? [])).toEqual({ q: '  bench PRESS ', limit: '50' })
    expect(analytics?.pathname).toBe('/api/v1/analytics/progression')
    expect(Object.fromEntries(analytics?.searchParams ?? [])).toEqual({ exerciseId: ID, metric: 'TOP_SET_WEIGHT' })
    expect(requested().some((u) => u.includes('exerciseName'))).toBe(false)
    expect(result.isError).not.toBe(true)
  })

  it('should_listCandidatesWithoutError_when_nameIsAmbiguous', async () => {
    // Given
    const { client, requested } = await setupWith(true, router([page([{ id: ID, name: 'Squat', equipment: 'barbell' }, { id: ID2, name: 'squat', equipment: 'body only' }])]))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseName: 'Squat', metric: 'TOP_SET_WEIGHT' } })
    // Then
    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain(ID)
    expect(textOf(result)).toContain(ID2)
    expect(textOf(result)).toContain('barbell')
    expect(requested()).toHaveLength(1)
  })

  it('should_offerClosestCandidates_when_noExactMatch', async () => {
    // Given
    const { client } = await setupWith(true, router([page([{ id: ID, name: 'Bench Press Close Grip' }])]))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseName: 'Bench', metric: 'TOP_SET_WEIGHT' } })
    // Then
    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain('Bench Press Close Grip')
    expect(textOf(result)).toContain(ID)
  })

  it('should_sayNoneFound_when_searchIsEmpty', async () => {
    // Given
    const { client, requested } = await setupWith(true, router([page([])]))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseName: 'Nothing', metric: 'TOP_SET_WEIGHT' } })
    // Then
    expect(result.isError).not.toBe(true)
    expect(textOf(result).toLowerCase()).toContain('no exercises')
    expect(requested()).toHaveLength(1)
  })

  it('should_reportExercisesScope_when_nameSearchIsForbidden', async () => {
    // Given
    const { client, requested } = await setupWith(true, () => new Response(JSON.stringify({ code: 'INSUFFICIENT_SCOPE' }), { status: 403 }))
    // When
    const result = await client.callTool({ name: 'get_progression', arguments: { exerciseName: 'Bench', metric: 'TOTAL_VOLUME' } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('exercises:read')
    expect(requested()).toHaveLength(1)
  })
})

const summary = {
  from: '2026-09-08', to: '2026-10-05', days: 28,
  sessions: {
    completed: 11, perWeek: 2.8, activeWeeks: 4, totalWeeks: 5, longestWeekStreak: 4,
    weeks: [
      { weekStart: '2026-09-07', sessions: 3 }, { weekStart: '2026-09-14', sessions: 2 },
      { weekStart: '2026-09-21', sessions: 3 }, { weekStart: '2026-09-28', sessions: 3 },
      { weekStart: '2026-10-05', sessions: 0 },
    ],
  },
  volume: {
    muscles: [{ muscle: 'chest', hardSets: 36, setsPerWeek: 9 }, { muscle: 'triceps', hardSets: 21.5, setsPerWeek: 5.4 }],
    notTrained: ['abductors', 'adductors', 'neck'], unattributedSets: 4,
  },
  topExercises: [{ exerciseId: ID, exerciseName: 'Bench Press', sessions: 4, workingSets: 16 }],
}

const setupSummary = (respond: (url: string) => Response = () => json(summary), today = '2026-10-05') =>
  harness((server, api) => registerAnalyticsTools(server, api, false, () => today), respond)

describe('resolveSummaryRange', () => {
  it.each([
    ['no dates', undefined, undefined, { from: '2026-09-08', to: '2026-10-05', defaulted: true }],
    ['to only', undefined, '2026-03-01', { from: '2026-02-02', to: '2026-03-01', defaulted: true }],
    ['from only', '2026-09-01', undefined, { from: '2026-09-01', to: '2026-10-05', defaulted: true }],
    ['both dates', '2026-01-01', '2026-02-01', { from: '2026-01-01', to: '2026-02-01', defaulted: false }],
    ['leap year', undefined, '2024-03-01', { from: '2024-02-03', to: '2024-03-01', defaulted: true }],
    ['year boundary', undefined, '2026-01-05', { from: '2025-12-09', to: '2026-01-05', defaulted: true }],
    ['future from', '2026-12-01', undefined, { from: '2026-12-01', to: '2026-10-05', defaulted: true }],
  ])('should_resolveUtcRange_when_%s', (_label, from, to, expected) => {
    // Given / When / Then
    expect(resolveSummaryRange('2026-10-05', from, to)).toEqual(expected)
  })
})

describe('get_training_summary', () => {
  it.each([
    [{}, '2026-09-08', '2026-10-05'],
    [{ to: '2026-10-01' }, '2026-09-04', '2026-10-01'],
    [{ from: '2026-09-01' }, '2026-09-01', '2026-10-05'],
    [{ from: '2026-09-08', to: '2026-10-05' }, '2026-09-08', '2026-10-05'],
  ])('should_sendOneGetWithResolvedDates_when_argumentsAre_%j', async (args, from, to) => {
    // Given
    const { client, requested, posts } = await setupSummary()
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: args })
    // Then
    expect(requested()).toEqual([`http://localhost:8080/api/v1/analytics/summary?from=${from}&to=${to}`])
    expect(posts()).toEqual([])
    expect(result.isError).not.toBe(true)
  })

  it('should_renderSummaryAndUtcGuidance_when_datesDefaulted', async () => {
    // Given
    const { client } = await setupSummary()
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: {} })
    // Then
    expect(textOf(result)).toBe([
      'Training summary 2026-09-08 to 2026-10-05 (28 days, UTC dates — pass from/to for a local period)',
      'Sessions: 11 completed, 2.8 per week, 4/5 active weeks, longest week streak 4',
      '2026-09-07: 3 sessions',
      '2026-09-14: 2 sessions',
      '2026-09-21: 3 sessions',
      '2026-09-28: 3 sessions',
      '2026-10-05: 0 sessions',
      'Hard sets per muscle:',
      'chest: 36 hard sets, 9 sets per week',
      'triceps: 21.5 hard sets, 5.4 sets per week',
      'Not trained: abductors, adductors, neck',
      'Unattributed sets: 4',
      'Top exercises:',
      `Bench Press (exerciseId ${ID}): 4 sessions, 16 working sets`,
    ].join('\n'))
  })

  it('should_omitUtcGuidance_when_bothDatesExplicit', async () => {
    // Given
    const { client } = await setupSummary()
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: { from: summary.from, to: summary.to } })
    // Then
    expect(textOf(result).split('\n')[0]).toBe('Training summary 2026-09-08 to 2026-10-05 (28 days)')
    expect(textOf(result)).not.toContain('UTC dates')
  })

  it('should_showZeroCounts_when_historyEmpty', async () => {
    // Given
    const { client } = await setupSummary(() => json({
      ...summary,
      sessions: { completed: 0, perWeek: 0, activeWeeks: 0, totalWeeks: 1, longestWeekStreak: 0, weeks: [{ weekStart: '2026-10-05', sessions: 0 }] },
      volume: { muscles: [], notTrained: ['chest', 'triceps'], unattributedSets: 0 }, topExercises: [],
    }))
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: {} })
    // Then
    expect(result.isError).not.toBe(true)
    expect(textOf(result)).toContain('Sessions: 0 completed, 0 per week, 0/1 active weeks, longest week streak 0')
    expect(textOf(result)).toContain('2026-10-05: 0 sessions')
    expect(textOf(result)).toContain('Not trained: chest, triceps')
    expect(textOf(result)).toContain('Unattributed sets: 0')
    expect(textOf(result)).not.toContain('undefined')
  })

  it.each([{ from: '2026-02-30' }, { to: '10/05/2026' }, { limit: 10 }])(
    'should_rejectWithoutFetching_when_inputInvalid_%j', async (args) => {
      // Given
      const { client, fetchFn } = await setupSummary()
      // When / Then
      expect(await rejected(client, 'get_training_summary', args)).toBe(true)
      expect(fetchFn).not.toHaveBeenCalled()
    },
  )

  it('should_showServerDetailWithoutChangingRange_when_fromIsFuture', async () => {
    // Given
    const detail = 'from must be on or before to'
    const { client, requested } = await setupSummary(() => new Response(JSON.stringify({ detail }), { status: 400 }), '2026-10-08')
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: { from: '2026-12-01' } })
    // Then
    expect(requested()).toEqual(['http://localhost:8080/api/v1/analytics/summary?from=2026-12-01&to=2026-10-08'])
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain(detail)
    expect(textOf(result)).toContain('Range sent: from 2026-12-01 to 2026-10-08')
  })

  it('should_notRepeatRange_when_bothDatesExplicitAndRequestFails', async () => {
    // Given
    const { client } = await setupSummary(() => new Response(JSON.stringify({ detail: 'bad' }), { status: 400 }), '2026-10-08')
    // When
    const result = await client.callTool({ name: 'get_training_summary', arguments: { from: '2026-10-01', to: '2026-10-02' } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).not.toContain('Range sent')
  })
})
