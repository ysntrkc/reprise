import { describe, expect, it } from 'vitest'
import { formatRoutineWrite } from '../format/routines.js'
import { rejected, setup as harness, textOf } from '../testing/harness.js'
import { registerCreateRoutine, registerCreateRoutineFromSession } from './writeRoutines.js'

const NORDIC = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a01'
const ROW_A = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a02'
const ROW_B = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a03'
const CHOSEN_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4aaa'
const SESSION = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a55'
const NOW = Date.UTC(2026, 9, 2, 10, 30, 0)
const UUIDV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const ALL = new Set(['routines:write', 'exercises:read', 'places:read'])
const WRITE_ONLY = new Set(['routines:write'])

const EXERCISES: Record<string, { id: string; name: string }[]> = {
  'nordic curl': [{ id: NORDIC, name: 'Nordic curl' }],
  row: [{ id: ROW_A, name: 'Row' }, { id: ROW_B, name: 'Row' }],
}

const SAVED = {
  id: CHOSEN_ID,
  name: 'Lower B',
  version: 1,
  exercises: [{ id: ROW_A, exerciseId: NORDIC, customName: 'Nordic curl', orderIndex: 0, targetSets: 3, targetReps: '6' }],
}

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

function api(onPost: Responder = () => json(SAVED, 201)): Responder {
  return (url, init) => {
    const u = new URL(url)
    if (init?.method === 'POST') return onPost(url, init)
    if (u.pathname.endsWith('/exercises')) return json({ items: EXERCISES[(u.searchParams.get('q') ?? '').toLowerCase()] ?? [], hasMore: false })
    return json({}, 404)
  }
}

const setup = (scopes: ReadonlySet<string> = ALL, respond: Responder = api()) =>
  harness((server, client) => { registerCreateRoutine(server, client, scopes, () => NOW) }, respond)

const nordic = { name: 'Lower B', exercises: [{ exerciseName: 'Nordic curl', targetSets: 3, targetReps: '6' }] }

describe('create_routine', () => {
  it('should_previewWithoutWritingAndEndWithTheConfirmCall_when_dryRunIsDefault', async () => {
    // Given
    const { client, posts, requested } = await setup()
    // When
    const result = await client.callTool({ name: 'create_routine', arguments: nordic })
    // Then
    const text = textOf(result)
    expect(posts()).toHaveLength(0)
    expect(requested().length).toBeGreaterThan(0)
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('Lower B')
    expect(text).toContain('#1 Nordic curl')
    expect(text).toContain('3 x 6')
    expect(text.trimEnd()).toMatch(/call create_routine again with the same arguments plus dryRun: false and id: "[0-9a-f-]{36}"$/)
  })

  it('should_postOnceWithTheGivenId_when_confirming', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({ name: 'create_routine', arguments: { ...nordic, id: CHOSEN_ID, dryRun: false } })
    // Then
    const sent = posts()
    expect(sent).toHaveLength(1)
    expect(new URL(sent[0]?.url ?? '').pathname).toBe('/api/v1/routines')
    const body = sent[0]?.body as { id: string; exercises: Record<string, unknown>[] }
    expect(body.id).toBe(CHOSEN_ID)
    expect(body.exercises[0]).toMatchObject({ exerciseId: NORDIC, orderIndex: 0, targetSets: 3, targetReps: '6' })
    expect(body.exercises[0]?.id).toMatch(UUIDV7)
    expect(body.exercises[0]).not.toHaveProperty('kind')
    expect(body.exercises[0]).not.toHaveProperty('bodyweight')
    expect(body.exercises[0]).not.toHaveProperty('exerciseName')
    expect(textOf(result)).toBe(formatRoutineWrite(SAVED))
  })

  it('should_returnCandidatesAndSendNothing_when_aNameIsAmbiguous', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({ name: 'create_routine', arguments: { name: 'X', exercises: [{ exerciseName: 'Row' }], dryRun: false } })
    // Then
    expect(posts()).toHaveLength(0)
    expect(textOf(result)).toContain('Several exercises are named "Row"')
    expect(textOf(result)).toContain('Nothing has been saved')
  })

  it('should_sayItMayHaveBeenSaved_when_theIdIsADuplicate', async () => {
    // Given
    const { client } = await setup(ALL, api(() => json({ code: 'DUPLICATE_RESOURCE', detail: 'exists' }, 409)))
    // When
    const result = await client.callTool({ name: 'create_routine', arguments: { ...nordic, id: CHOSEN_ID, dryRun: false } })
    // Then
    expect(textOf(result)).toContain('list_routines')
  })

  it('should_refuseExerciseName_when_tokenLacksExercisesRead', async () => {
    // Given
    const { client, fetchFn } = await setup(WRITE_ONLY)
    // When
    const refused = await rejected(client, 'create_routine', nordic)
    // Then
    expect(refused).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_defaultTargetSetsFromArrayLength_when_targetSetsOmitted', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({
      name: 'create_routine',
      arguments: {
        name: 'Lower B',
        exercises: [{ exerciseName: 'Nordic curl', targetSetReps: ['12', '10', '8'] }],
        id: CHOSEN_ID,
        dryRun: false,
      },
    })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    const body = sent[0]?.body as { exercises: Record<string, unknown>[] }
    expect(body.exercises[0]?.targetSets).toBe(3)
    expect(body.exercises[0]?.targetSetReps).toEqual(['12', '10', '8'])
  })

  it('should_refuseAndSendNothing_when_targetSetsDiffersFromArrayLength', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({
      name: 'create_routine',
      arguments: {
        name: 'Lower B',
        exercises: [{ exerciseName: 'Nordic curl', targetSets: 4, targetSetReps: ['12', '10', '8'] }],
        id: CHOSEN_ID,
        dryRun: false,
      },
    })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Exercise 1 has 3 per-set reps but targetSets 4: send targetSetReps with 4 values, or targetReps to make every set the same.')
    expect(posts()).toHaveLength(0)
  })

  it('should_collapseEqualElementsToScalar_when_allElementsMatch', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({
      name: 'create_routine',
      arguments: {
        name: 'Lower B',
        exercises: [{ exerciseName: 'Nordic curl', targetSetReps: ['8', '8', '8'] }],
        id: CHOSEN_ID,
        dryRun: false,
      },
    })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    const body = sent[0]?.body as { exercises: Record<string, unknown>[] }
    expect(body.exercises[0]?.targetSets).toBe(3)
    expect(body.exercises[0]?.targetReps).toBe('8')
    expect(body.exercises[0]?.targetSetReps).toBeUndefined()
  })

  it('should_passThroughPerSetWeightsWithNull_when_provided', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({
      name: 'create_routine',
      arguments: {
        name: 'Lower B',
        exercises: [{ exerciseName: 'Nordic curl', targetSets: 3, targetSetWeightsKg: [60, null, 70] }],
        id: CHOSEN_ID,
        dryRun: false,
      },
    })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    const body = sent[0]?.body as { exercises: Record<string, unknown>[] }
    expect(body.exercises[0]?.targetSetWeightsKg).toEqual([60, null, 70])
  })

  it('should_formatPerSetRepsAndWeights_when_previewingCreate', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await client.callTool({
      name: 'create_routine',
      arguments: {
        name: 'Lower B',
        exercises: [{
          exerciseName: 'Nordic curl',
          targetSetReps: ['12', '10', '8'],
          targetSetWeightsKg: [60, 65, 70],
        }],
      },
    })
    // Then
    expect(posts()).toHaveLength(0)
    const text = textOf(result)
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('target: 12 / 10 / 8')
    expect(text).toContain('start: 60 / 65 / 70 kg')
  })
})

const FROM_PATH = `/api/v1/routines/from-session/${SESSION}`
const FROM_ROUTINE = { id: CHOSEN_ID, name: 'Push day', version: 0, exercises: [{ exerciseId: NORDIC, customName: 'Nordic curl', orderIndex: 0, targetSets: 3, targetReps: '6' }] }

const fromSetup = () => harness((server, client) => { registerCreateRoutineFromSession(server, client, () => NOW) }, api(() => json(FROM_ROUTINE, 200)))

describe('create_routine_from_session', () => {
  it('should_sendDryRunTrueWithAGeneratedId_when_previewing', async () => {
    // Given
    const { client, posts } = await fromSetup()
    // When
    const text = textOf(await client.callTool({ name: 'create_routine_from_session', arguments: { sessionId: SESSION } }))
    // Then
    const sent = posts()
    expect(sent).toHaveLength(1)
    const url = new URL(sent[0]?.url ?? '')
    expect(url.pathname).toBe(FROM_PATH)
    expect([...url.searchParams.entries()]).toEqual([['dryRun', 'true']])
    const body = sent[0]?.body as { id: string }
    expect(body.id).toMatch(UUIDV7)
    expect(body).toEqual({ id: body.id })
    expect(text).toContain('Push day')
    expect(text.trimEnd().endsWith(`plus dryRun: false and id: "${body.id}"`)).toBe(true)
  })

  it('should_sendDryRunFalseWithTheSameId_when_confirming', async () => {
    // Given
    const { client, posts } = await fromSetup()
    // When
    const text = textOf(await client.callTool({ name: 'create_routine_from_session', arguments: { sessionId: SESSION, id: CHOSEN_ID, dryRun: false } }))
    // Then
    const sent = posts()
    expect([...new URL(sent[0]?.url ?? '').searchParams.entries()]).toEqual([['dryRun', 'false']])
    expect(sent[0]?.body).toEqual({ id: CHOSEN_ID })
    expect(text).toBe(formatRoutineWrite(FROM_ROUTINE))
  })

  it('should_passNameAndDescription_when_given', async () => {
    // Given
    const { client, posts } = await fromSetup()
    // When
    await client.callTool({ name: 'create_routine_from_session', arguments: { sessionId: SESSION, id: CHOSEN_ID, name: 'Mine', description: 'd' } })
    // Then
    expect(posts()[0]?.body).toEqual({ id: CHOSEN_ID, name: 'Mine', description: 'd' })
  })

  it('should_formatPerSetReps_when_previewingFromSessionWithPyramid', async () => {
    // Given: server from-session response contains a pyramid
    const pyramidRoutine = {
      id: CHOSEN_ID,
      name: 'Pyramid day',
      version: 0,
      exercises: [
        {
          exerciseId: NORDIC,
          customName: 'Nordic curl',
          orderIndex: 0,
          targetSets: 3,
          targetSetReps: ['12', '10', '8'],
        },
      ],
    }
    const { client, posts } = await harness(
      (server, c) => { registerCreateRoutineFromSession(server, c, () => NOW) },
      api(() => json(pyramidRoutine, 200)),
    )
    // When
    const text = textOf(await client.callTool({ name: 'create_routine_from_session', arguments: { sessionId: SESSION } }))
    // Then
    expect(posts()).toHaveLength(1)
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('Pyramid day')
    expect(text).toContain('12 / 10 / 8')
  })
})
