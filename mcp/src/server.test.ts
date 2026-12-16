import { describe, expect, it, vi } from 'vitest'
import { Client } from '@modelcontextprotocol/client'
import { InMemoryTransport } from '@modelcontextprotocol/server'
import { RepriseClient } from './client/RepriseClient.js'
import { textOf } from './testing/harness.js'
import { buildServer } from './server.js'

const ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b'

const ALL = ['exercises:read', 'sessions:read', 'routines:read', 'measurements:read', 'analytics:read']

const respond = (url: string): Response => {
  if (url.includes('/analytics/')) {
    return new Response(JSON.stringify({ exerciseId: ID, exerciseName: 'Bench', metric: 'TOP_SET_WEIGHT', unit: 'kg', points: [] }), { status: 200 })
  }
  return new Response(JSON.stringify({ items: [], hasMore: false }), { status: 200 })
}

async function connectWith(scopes: string[]) {
  const fetchFn = vi.fn<(url: string) => Promise<Response>>((url) => Promise.resolve(respond(url)))
  const api = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', (url) => fetchFn(url instanceof Request ? url.url : url.toString()))
  const server = buildServer(api, new Set(scopes))
  const [a, b] = InMemoryTransport.createLinkedPair()
  const client = new Client({ name: 'c', version: '0.0.0' })
  await Promise.all([server.connect(a), client.connect(b)])
  const names = async () => (await client.listTools()).tools.map((t) => t.name).sort()
  const promptNames = async () => (await client.listPrompts()).prompts.map((p) => p.name).sort()
  return { client, fetchFn, names, promptNames }
}

describe('buildServer', () => {
  it('should_registerNoTools_when_noScopesHeld', async () => {
    // Given
    const { names } = await connectWith([])
    // When / Then
    expect(await names()).toEqual([])
  })

  it('should_registerCreateCustomExerciseOnly_when_onlyExercisesWriteHeld', async () => {
    // Given
    const { names } = await connectWith(['exercises:write'])
    // When / Then
    expect(await names()).toEqual(['create_custom_exercise'])
  })

  it('should_registerAllExerciseTools_when_bothExerciseScopesHeld', async () => {
    // Given
    const { names } = await connectWith(['exercises:write', 'exercises:read'])
    // When / Then
    expect(await names()).toEqual([
      'create_custom_exercise',
      'delete_custom_exercise',
      'get_exercise',
      'search_exercises',
      'update_custom_exercise',
    ])
  })

  it('should_registerListSymptomsOnly_when_onlySymptomsReadHeld', async () => {
    // Given
    const { names } = await connectWith(['symptoms:read'])
    // When / Then
    expect(await names()).toEqual(['list_symptoms'])
  })

  it('should_registerLogSymptomWithExerciseNameOnlyWithExercisesRead_when_symptomsWriteHeld', async () => {
    // Given
    const plain = await connectWith(['symptoms:write'])
    const named = await connectWith(['symptoms:write', 'exercises:read'])
    // When
    const plainTool = (await plain.client.listTools()).tools.find((t) => t.name === 'log_symptom')
    const namedTool = (await named.client.listTools()).tools.find((t) => t.name === 'log_symptom')
    // Then
    expect(await plain.names()).toEqual(['log_symptom'])
    expect(Object.keys(plainTool?.inputSchema.properties ?? {})).not.toContain('exerciseName')
    expect(Object.keys(namedTool?.inputSchema.properties ?? {})).toContain('exerciseName')
  })

  it('should_registerUpdateAndDeleteSymptom_when_bothSymptomScopesHeld', async () => {
    const { names } = await connectWith(['symptoms:read', 'symptoms:write'])
    expect(await names()).toEqual(['delete_symptom', 'list_symptoms', 'log_symptom', 'update_symptom'])
  })

  it('should_declareAllFourHintsMatchingEachToolsVerb_when_everyScopeHeld', async () => {
    // Given: every scope, and analytics without exercises:read for get_progression's other registration
    const WRITE = ['exercises:write', 'sessions:write', 'routines:write', 'measurements:write', 'symptoms:write']
    const full = await connectWith([...ALL, ...WRITE, 'places:read', 'symptoms:read'])
    const idOnly = await connectWith(['analytics:read'])
    const read = { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false }
    const create = { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false }
    const change = { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false }
    const expected = (name: string) =>
      /^(get|list|search)_/.test(name) ? read : /^(create|log)_/.test(name) ? create : /^(update|delete|complete|edit)_/.test(name) ? change : undefined
    // When
    const fullTools = (await full.client.listTools()).tools
    const idOnlyTools = (await idOnly.client.listTools()).tools
    const tools = [...fullTools, ...idOnlyTools]
    // Then
    expect(fullTools).toHaveLength(29)
    expect(idOnlyTools.map((t) => t.name)).toContain('get_progression')
    for (const tool of tools) expect({ name: tool.name, hints: tool.annotations }).toEqual({ name: tool.name, hints: expected(tool.name) })
  })

  it('should_registerNoWriteTools_when_onlyReadScopesHeld', async () => {
    // Given
    const { names } = await connectWith([...ALL, 'places:read'])
    // When
    const registered = await names()
    // Then
    expect(registered).toHaveLength(11)
    expect(registered).not.toContain('create_workout_session')
    expect(registered).not.toContain('create_session_from_routine')
    expect(registered).not.toContain('complete_workout_session')
    expect(registered).not.toContain('log_body_measurement')
  })

  it('should_registerCreateToolsButNotComplete_when_onlySessionsWriteHeld', async () => {
    // Given
    const { names } = await connectWith(['sessions:write'])
    // When / Then
    expect(await names()).toEqual(['create_session_from_routine', 'create_workout_session'])
  })

  it('should_registerCreateRoutineToolsOnly_when_onlyRoutinesWriteHeld', async () => {
    // Given
    const { names } = await connectWith(['routines:write'])
    // When / Then
    expect(await names()).toEqual(['create_routine', 'create_routine_from_session'])
  })

  it('should_registerUpdateAndDeleteRoutine_when_bothRoutineScopesHeld', async () => {
    // Given
    const { names } = await connectWith(['routines:write', 'routines:read'])
    // When
    const registered = await names()
    // Then
    expect(registered).toEqual(expect.arrayContaining(['create_routine', 'create_routine_from_session', 'update_routine', 'delete_routine']))
  })

  it('should_registerComplete_when_bothSessionScopesHeld', async () => {
    // Given
    const { names } = await connectWith(['sessions:write', 'sessions:read'])
    // When / Then
    expect(await names()).toEqual(
      ['complete_workout_session', 'create_session_from_routine', 'create_workout_session', 'delete_workout_session', 'edit_session_sets', 'get_last_values', 'get_workout_session', 'list_workout_sessions', 'update_workout_session'],
    )
  })

  it('should_advertiseUpdatePlaceOnlyWithPlacesRead_when_updatingASession', async () => {
    // Given
    const bare = await connectWith(['sessions:write', 'sessions:read'])
    const named = await connectWith(['sessions:write', 'sessions:read', 'places:read'])
    // When
    const inputSchema = async (c: Awaited<ReturnType<typeof connectWith>>) =>
      JSON.stringify((await c.client.listTools()).tools.find((t) => t.name === 'update_workout_session')?.inputSchema)
    // Then
    expect(await inputSchema(bare)).not.toContain('"place"')
    expect(await inputSchema(named)).toContain('"place"')
  })

  it('should_advertiseListPlaceOnlyWithPlacesRead_when_listingSessions', async () => {
    // Given
    const bare = await connectWith(['sessions:read'])
    const named = await connectWith(['sessions:read', 'places:read'])
    // When
    const inputSchema = async (c: Awaited<ReturnType<typeof connectWith>>) =>
      JSON.stringify((await c.client.listTools()).tools.find((t) => t.name === 'list_workout_sessions')?.inputSchema)
    // Then
    expect(await inputSchema(bare)).not.toContain('"place"')
    expect(await inputSchema(named)).toContain('"place"')
    expect(await inputSchema(bare)).toContain('"placeId"')
    expect(await inputSchema(named)).toContain('"placeId"')
  })

  it('should_registerEditSessionSetsOnlyWithBothSessionScopes_when_connecting', async () => {
    // Given
    const both = await connectWith(['sessions:write', 'sessions:read'])
    const writeOnly = await connectWith(['sessions:write'])
    // When / Then
    expect(await both.names()).toContain('edit_session_sets')
    expect(await writeOnly.names()).not.toContain('edit_session_sets')
  })

  it('should_registerUpdateNowhere_when_sessionsReadIsMissing', async () => {
    // Given
    const { names } = await connectWith(['sessions:write'])
    // When / Then
    expect(await names()).not.toContain('update_workout_session')
  })

  it('should_registerDeleteNowhere_when_eitherSessionScopeIsMissing', async () => {
    // Given
    const writeOnly = await connectWith(['sessions:write'])
    const readOnly = await connectWith(['sessions:read'])
    // When / Then
    expect(await writeOnly.names()).not.toContain('delete_workout_session')
    expect(await readOnly.names()).not.toContain('delete_workout_session')
  })

  it('should_registerCompleteNowhere_when_onlySessionsReadHeld', async () => {
    // Given
    const { names } = await connectWith(['sessions:read'])
    // When / Then
    expect(await names()).not.toContain('complete_workout_session')
  })

  it('should_registerOnlyLogBodyMeasurement_when_onlyMeasurementsWriteHeld', async () => {
    // Given
    const { names } = await connectWith(['measurements:write'])
    // When / Then
    expect(await names()).toEqual(['log_body_measurement'])
  })

  it('should_advertiseNameFieldsOnlyWithTheirReadScopes_when_creatingASession', async () => {
    // Given
    const bare = await connectWith(['sessions:write'])
    const named = await connectWith(['sessions:write', 'exercises:read', 'places:read'])
    // When
    const inputSchema = async (c: Awaited<ReturnType<typeof connectWith>>) => {
      const tool = (await c.client.listTools()).tools.find((t) => t.name === 'create_workout_session')
      return JSON.stringify(tool?.inputSchema)
    }
    const withoutScopes = await inputSchema(bare)
    const withScopes = await inputSchema(named)
    // Then
    expect(withoutScopes).not.toContain('exerciseName')
    expect(withoutScopes).not.toContain('"place"')
    expect(withScopes).toContain('exerciseName')
    expect(withScopes).toContain('"place"')
  })

  it('should_registerElevenReadAndSevenWriteTools_when_allScopesHeld', async () => {
    // Given
    const { names } = await connectWith([...ALL, 'places:read', 'sessions:write', 'measurements:write'])
    // When / Then
    expect(await names()).toEqual(
      [
        'get_exercise', 'search_exercises', 'get_last_values', 'get_workout_session', 'list_workout_sessions',
        'get_routine', 'list_routines', 'list_body_measurements', 'get_personal_records', 'get_progression', 'get_training_summary',
        'create_workout_session', 'create_session_from_routine', 'complete_workout_session', 'update_workout_session', 'delete_workout_session', 'edit_session_sets', 'log_body_measurement',
      ].sort(),
    )
  })

  it.each([
    ['exercises:read', ['get_exercise', 'search_exercises']],
    ['sessions:read', ['get_last_values', 'get_workout_session', 'list_workout_sessions']],
    ['routines:read', ['get_routine', 'list_routines']],
    ['measurements:read', ['list_body_measurements']],
    ['analytics:read', ['get_personal_records', 'get_progression', 'get_training_summary']],
  ])('should_registerOnlyThatFamily_when_only_%s_held', async (scope, expected) => {
    // Given
    const { names } = await connectWith([scope])
    // When / Then
    expect(await names()).toEqual(expected)
  })

  it('should_registerElevenTools_when_allReadScopesHeld', async () => {
    // Given
    const { names } = await connectWith(ALL)
    // When / Then
    expect(await names()).toEqual(
      [
        'get_exercise', 'search_exercises', 'get_last_values', 'get_workout_session', 'list_workout_sessions',
        'get_routine', 'list_routines', 'list_body_measurements', 'get_personal_records', 'get_progression', 'get_training_summary',
      ].sort(),
    )
  })

  it('should_advertiseExerciseName_only_when_exercisesReadHeld', async () => {
    // Given
    const without = await connectWith(['analytics:read'])
    const withScope = await connectWith(['analytics:read', 'exercises:read'])
    // When
    const props = async (c: Awaited<ReturnType<typeof connectWith>>) => {
      const tool = (await c.client.listTools()).tools.find((t) => t.name === 'get_progression')
      return Object.keys((tool?.inputSchema as { properties: Record<string, unknown> }).properties)
    }
    // Then
    expect(await props(without)).not.toContain('exerciseName')
    expect(await props(withScope)).toContain('exerciseName')
  })

  it('should_routeCallsToTheApi_when_toolInvokedThroughBuiltServer', async () => {
    // Given
    const { client, fetchFn } = await connectWith(ALL)
    // When
    const calls = [
      { name: 'search_exercises', arguments: {} },
      { name: 'list_workout_sessions', arguments: {} },
      { name: 'list_routines', arguments: {} },
      { name: 'list_body_measurements', arguments: {} },
      { name: 'get_progression', arguments: { exerciseId: ID, metric: 'TOP_SET_WEIGHT' } },
    ]
    const results = []
    for (const c of calls) results.push(await client.callTool(c))
    // Then
    expect(results.every((r) => r.isError !== true)).toBe(true)
    expect(textOf(results[4])).toBeTruthy()
    const paths = fetchFn.mock.calls.map((c) => new URL(c[0]).pathname)
    expect(paths).toEqual([
      '/api/v1/exercises',
      '/api/v1/workout-sessions',
      '/api/v1/routines',
      '/api/v1/body-measurements',
      '/api/v1/analytics/progression',
    ])
  })

  it('should_registerPlanNextSessionPrompt_when_routinesReadAndSessionsReadHeld', async () => {
    // Given
    const { promptNames } = await connectWith(['routines:read', 'sessions:read'])
    // When / Then
    expect(await promptNames()).toEqual(['plan_next_session'])
  })

  it('should_registerLogFromNotesPrompt_when_sessionsWriteHeld', async () => {
    // Given
    const { promptNames } = await connectWith(['sessions:write'])
    // When / Then
    expect(await promptNames()).toEqual(['log_from_notes'])
  })

  it('should_registerReviewTrainingPeriodPrompt_when_analyticsReadHeld', async () => {
    // Given
    const { promptNames } = await connectWith(['analytics:read'])
    // When / Then
    expect(await promptNames()).toEqual(['review_training_period'])
  })

  it('should_registerNoPrompts_when_noPromptScopesHeld', async () => {
    // Given
    const { promptNames } = await connectWith(['exercises:read'])
    // When / Then
    expect(await promptNames()).toEqual([])
  })
})
