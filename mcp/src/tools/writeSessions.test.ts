import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE } from './confirm.js'
import { rejected, setup as harness, stubHandler, textOf } from '../testing/harness.js'
import { registerCompleteWorkoutSession, registerCreateSessionFromRoutine, registerCreateWorkoutSession } from './writeSessions.js'

const BENCH = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a01'
const PLANK = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a02'
const HOME = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a03'
const OTHER = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a04'
const CHOSEN_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4aaa'
const NOW = Date.UTC(2026, 8, 29, 10, 30, 0)
const NOW_ISO = '2026-09-29T10:30:00.000Z'
const UUIDV7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

const ALL = new Set(['sessions:write', 'exercises:read', 'places:read'])
const WRITE_ONLY = new Set(['sessions:write'])

const EXERCISES: Record<string, { id: string; name: string }[]> = {
  'bench press': [{ id: BENCH, name: 'Bench Press' }],
  plank: [{ id: PLANK, name: 'Plank' }],
  row: [{ id: BENCH, name: 'Row' }, { id: PLANK, name: 'Row' }],
}
const PLACES = [{ id: HOME, name: 'Home gym' }, { id: OTHER, name: 'Office' }, { id: PLANK, name: 'Office' }]

const CREATED = {
  id: CHOSEN_ID,
  performedOn: '2026-09-29',
  status: 'COMPLETED',
  note: 'the server said this',
  version: 1,
  placeId: HOME,
  exercises: [{ exerciseId: BENCH, customName: 'Bench Press', kind: 'STRENGTH', sets: [{ setIndex: 0, setType: 'WORKING', reps: 5, weightKg: 100 }] }],
}

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

function api(overrides: Responder = () => json(CREATED, 201)): Responder {
  return (url, init) => {
    const u = new URL(url)
    if (init?.method === 'POST') return overrides(url, init)
    if (u.pathname.endsWith('/exercises')) {
      const items = EXERCISES[(u.searchParams.get('q') ?? '').toLowerCase()] ?? []
      return json({ items, hasMore: false })
    }
    if (u.pathname.endsWith('/places')) return json(PLACES)
    return json({}, 404)
  }
}

const setup = (scopes: ReadonlySet<string> = ALL, respond: Responder = api()) =>
  harness((server, client) => { registerCreateWorkoutSession(server, client, scopes, () => NOW) }, respond)

const call = (client: Awaited<ReturnType<typeof setup>>['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'create_workout_session', arguments: args })

const baseArgs = {
  performedOn: '2026-09-29',
  place: 'Home gym',
  exercises: [
    { exerciseName: 'Bench Press', kind: 'STRENGTH', sets: [{ setType: 'WARMUP', reps: 10, weightKg: 40 }, { setType: 'WORKING', reps: 5, weightKg: 100, rir: 2 }] },
    { exerciseName: 'Plank', bodyweight: true, note: 'slow', sets: [{ durationSeconds: 60 }] },
  ],
}

describe('create_workout_session schema variants', () => {
  it('should_rejectNameFieldsWithZeroFetch_when_scopesAreAbsent', async () => {
    // Given
    const { client, fetchFn } = await setup(WRITE_ONLY)
    // When
    const byExercise = await rejected(client, 'create_workout_session', { performedOn: '2026-09-29', exercises: [{ exerciseName: 'Plank', sets: [{ reps: 1 }] }] })
    const byPlace = await rejected(client, 'create_workout_session', { performedOn: '2026-09-29', place: 'Home gym', exercises: [{ exerciseId: PLANK, sets: [{ reps: 1 }] }] })
    // Then
    expect(byExercise).toBe(true)
    expect(byPlace).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_rejectIdAndNameTogetherOrNeither_when_nameIsOffered', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const both = await rejected(client, 'create_workout_session', { performedOn: '2026-09-29', exercises: [{ exerciseId: PLANK, exerciseName: 'Plank', sets: [{ reps: 1 }] }] })
    const neither = await rejected(client, 'create_workout_session', { performedOn: '2026-09-29', exercises: [{ sets: [{ reps: 1 }] }] })
    // Then
    expect(both).toBe(true)
    expect(neither).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_acceptIdOnlyInput_when_noReadScopeIsHeld', async () => {
    // Given
    const { client, posts, fetchFn } = await setup(WRITE_ONLY)
    // When
    const result = await call(client, { performedOn: '2026-09-29', placeId: HOME, exercises: [{ exerciseId: PLANK, sets: [{ reps: 1 }] }] })
    // Then
    expect(result.isError).not.toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
    expect(posts()).toHaveLength(0)
    expect(textOf(result)).toContain(`Place: id ${HOME}`)
  })
})

describe('create_workout_session listing', () => {
  const schemaOf = async (scopes: ReadonlySet<string>) => {
    const { client } = await setup(scopes)
    const { tools } = await client.listTools()
    return JSON.stringify(tools.find((t) => t.name === 'create_workout_session')?.inputSchema)
  }

  it('should_offerNameFieldsInTheListedSchema_only_whenTheirScopesAreHeld', async () => {
    // Given / When
    const full = await schemaOf(ALL)
    const idOnly = await schemaOf(WRITE_ONLY)
    // Then
    expect(full).toContain('exerciseName')
    expect(full).toContain('"place"')
    expect(idOnly).toContain('exerciseId')
    expect(idOnly).not.toContain('exerciseName')
    expect(idOnly).not.toContain('"place"')
  })
})

describe('create_workout_session preview', () => {
  it('should_resolveNamesButSendNoPost_when_dryRunDefaults', async () => {
    // Given
    const { client, requested, posts } = await setup()
    // When
    const result = await call(client, baseArgs)
    // Then
    expect(result.isError).not.toBe(true)
    expect(requested().some((u) => u.includes('/exercises'))).toBe(true)
    expect(requested().some((u) => u.includes('/places'))).toBe(true)
    expect(posts()).toHaveLength(0)
  })

  it('should_showEverySetTheIdAndTheFollowUp_when_previewing', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, baseArgs))
    // Then
    expect(text).toContain('Preview — nothing has been saved.')
    expect(text).toContain(`Home gym (id ${HOME})`)
    expect(text).toContain(`Bench Press (id ${BENCH})`)
    expect(text).toContain(`Plank (id ${PLANK})`)
    expect(text).toContain('10 x 40 kg')
    expect(text).toContain('5 x 100 kg')
    expect(text).toContain('RIR: 2')
    expect(text).toContain('60 s')
    const id = /Session id: (\S+)/.exec(text)?.[1] ?? ''
    expect(id).toMatch(UUIDV7)
    expect(text).toContain(`To save, call create_workout_session again with the same arguments plus dryRun: false, id: "${id}", completedAt: "${NOW_ISO}"`)
  })

  it('should_useTheSuppliedId_when_previewing', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...baseArgs, id: CHOSEN_ID }))
    // Then
    expect(text).toContain(`Session id: ${CHOSEN_ID}`)
  })

  it('should_captureCompletedAtFromTheClock_when_completedWithoutOne', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, baseArgs))
    // Then
    expect(text).toContain(`Completed at: ${NOW_ISO}`)
    expect(text).toContain(`completedAt: "${NOW_ISO}"`)
  })

  it('should_notRepeatCompletedAtInTheFollowUp_when_theCallerSuppliedIt', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...baseArgs, completedAt: '2026-09-29T08:00:00Z' }))
    // Then
    expect(text).toContain('Completed at: 2026-09-29T08:00:00Z')
    expect(text).not.toContain('completedAt: "')
  })

  it('should_omitCompletedAt_when_statusIsDraft', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...baseArgs, status: 'DRAFT' }))
    // Then
    expect(text).toContain('DRAFT')
    expect(text).not.toContain('Completed at')
    expect(text).not.toContain('completedAt')
  })
})

describe('create_workout_session confirmation', () => {
  it('should_postOnceWithThePreviewedPayload_when_confirmedWithTheHandedOffId', async () => {
    // Given
    const { client, posts } = await setup()
    const preview = textOf(await call(client, baseArgs))
    const id = /Session id: (\S+)/.exec(preview)?.[1] ?? ''
    const completedAt = /completedAt: "([^"]+)"/.exec(preview)?.[1]
    // When
    const result = await call(client, { ...baseArgs, dryRun: false, id, completedAt })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    expect(sent[0]?.method).toBe('POST')
    expect(new URL(sent[0]?.url ?? '').pathname).toBe('/api/v1/workout-sessions')
    expect(sent[0]?.body).toEqual({
      id,
      performedOn: '2026-09-29',
      status: 'COMPLETED',
      completedAt: NOW_ISO,
      placeId: HOME,
      exercises: [
        {
          exerciseId: BENCH,
          orderIndex: 0,
          kind: 'STRENGTH',
          sets: [
            { setIndex: 0, setType: 'WARMUP', reps: 10, weightKg: 40 },
            { setIndex: 1, setType: 'WORKING', reps: 5, weightKg: 100, rir: 2 },
          ],
        },
        { exerciseId: PLANK, orderIndex: 1, bodyweight: true, note: 'slow', sets: [{ setIndex: 0, durationSeconds: 60 }] },
      ],
    })
  })

  it('should_stampCompletedAtAtWriteTime_when_confirmingWithoutOne', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await call(client, { ...baseArgs, dryRun: false })
    // Then
    const body = posts()[0]?.body as { completedAt?: string; id?: string }
    expect(body.completedAt).toBe(NOW_ISO)
    expect(body.id).toMatch(UUIDV7)
  })

  it('should_sendNoCompletedAtOrRoutineOrClientTime_when_draftIsWritten', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await call(client, { ...baseArgs, status: 'DRAFT', dryRun: false })
    // Then
    const body = posts()[0]?.body as Record<string, unknown>
    expect(body.status).toBe('DRAFT')
    for (const key of ['completedAt', 'routineId', 'clientUpdatedAt']) expect(key in body).toBe(false)
  })

  it('should_sendKindOnlyWhenGiven_and_useIdsDirectly', async () => {
    // Given
    const { client, posts } = await setup(WRITE_ONLY)
    // When
    await call(client, { performedOn: '2026-09-29', dryRun: false, exercises: [{ exerciseId: PLANK, sets: [{ reps: 1 }] }] })
    // Then
    const body = posts()[0]?.body as { exercises: Record<string, unknown>[] }
    expect('kind' in (body.exercises[0] ?? {})).toBe(false)
    expect(body.exercises[0]?.exerciseId).toBe(PLANK)
  })

  it('should_formatTheServerResponse_when_saved', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { ...baseArgs, note: 'my note', dryRun: false }))
    // Then
    expect(text.startsWith('Saved.')).toBe(true)
    expect(text).toContain('the server said this')
    expect(text).not.toContain('my note')
    expect(text).toContain('Version 1.')
    expect(text).toContain('after its next sync')
  })
})

describe('create_workout_session failure handling', () => {
  it('should_sendNoPost_when_aLaterExerciseIsAmbiguous', async () => {
    // Given
    const { client, posts } = await setup()
    const args = { ...baseArgs, dryRun: false, exercises: [baseArgs.exercises[0], { exerciseName: 'Row', sets: [{ reps: 8 }] }] }
    // When
    const result = await call(client, args)
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(0)
    expect(textOf(result)).toContain('Several exercises are named "Row"')
    expect(textOf(result)).toContain(`exerciseId ${PLANK}`.replace('exerciseId ', 'id '))
  })

  it('should_sendNoPost_when_thePlaceIsAmbiguous', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await call(client, { ...baseArgs, place: 'Office', dryRun: false })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(0)
    expect(textOf(result)).toContain('Several places are named "Office"')
  })

  it('should_combineEveryChooseText_when_severalNamesNeedChoosing', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const result = await call(client, { ...baseArgs, place: 'Nowhere', exercises: [{ exerciseName: 'Row', sets: [{ reps: 8 }] }, { exerciseName: 'Unknown', sets: [{ reps: 1 }] }] })
    // Then
    const text = textOf(result)
    expect(text).toContain('Several exercises are named "Row"')
    expect(text).toContain('No exercises found matching "Unknown"')
    expect(text).toContain('No place is named "Nowhere"')
    expect(posts()).toHaveLength(0)
  })

  it('should_reportADuplicateId_when_serverAnswers409', async () => {
    // Given
    const problem = json({ code: 'DUPLICATE_RESOURCE', detail: 'A session with that id already exists' }, 409)
    const { client } = await setup(ALL, api(() => problem.clone()))
    // When
    const result = await call(client, { ...baseArgs, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('already exists')
  })

  it('should_pointAtTheOperatorSwitch_when_featureIsDisabled', async () => {
    // Given
    const { client, posts } = await setup(ALL, api(() => json({ code: 'FEATURE_DISABLED' }, 403)))
    // When
    const result = await call(client, { ...baseArgs, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('app.features.mcp-write-tools')
    expect(posts()).toHaveLength(1)
  })

  it('should_neverRetryTheWrite_when_serverFails', async () => {
    // Given
    const { client, posts } = await setup(ALL, api(() => json({}, 503)))
    // When
    const result = await call(client, { ...baseArgs, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(posts()).toHaveLength(1)
  })

  it('should_reportTheReadScope_when_resolutionIsForbidden', async () => {
    // Given
    const { client, posts } = await setup(ALL, (_url, init) => (init?.method === 'POST' ? json(CREATED, 201) : json({}, 403)))
    // When
    const result = await call(client, baseArgs)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('exercises:read')
    expect(posts()).toHaveLength(0)
  })

  it('should_reportThePlacesScope_when_placeLookupIsForbidden', async () => {
    // Given
    const respond: Responder = (url, init) => (new URL(url).pathname.endsWith('/places') ? json({}, 403) : api()(url, init))
    const { client } = await setup(ALL, respond)
    // When
    const result = await call(client, baseArgs)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('places:read')
  })
})

const ROUTINE = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4b01'
const DRAFT_NOTE = 'composed from the routine by the server'
const FROM_ROUTINE_PATH = `/api/v1/workout-sessions/from-routine/${ROUTINE}`

/** A fake server for from-routine: echoes the sent id, stores nothing on dryRun=true, and 409s a reused id. */
function routineApi(): Responder {
  const stored = new Set<string>()
  return (url, init) => {
    const u = new URL(url)
    if (init?.method === 'POST') {
      const body = JSON.parse(init.body as string) as { id?: string; placeId?: string; performedOn?: string }
      const draft = {
        id: body.id,
        routineId: ROUTINE,
        performedOn: body.performedOn ?? '2026-09-29',
        status: 'DRAFT',
        note: DRAFT_NOTE,
        version: 0,
        ...(body.placeId === undefined ? {} : { placeId: body.placeId }),
        exercises: [{ exerciseId: BENCH, customName: 'Bench Press', kind: 'STRENGTH', targetSets: 3, targetReps: 5, sets: [{ setIndex: 0, setType: 'WORKING', reps: 5, weightKg: 90 }] }],
      }
      if (u.searchParams.get('dryRun') === 'true') return json(draft, 200)
      if (stored.has(body.id ?? '')) return json({ code: 'DUPLICATE_RESOURCE', detail: 'A session with that id already exists' }, 409)
      stored.add(body.id ?? '')
      return json(draft, 201)
    }
    if (u.pathname.endsWith('/places')) return json(PLACES)
    return json({}, 404)
  }
}

const routineSetup = (hasPlacesRead = true, respond: Responder = routineApi()) =>
  harness((server, client) => { registerCreateSessionFromRoutine(server, client, hasPlacesRead, () => NOW) }, respond)

const draftCall = (client: Awaited<ReturnType<typeof routineSetup>>['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'create_session_from_routine', arguments: args })

describe('create_session_from_routine preview', () => {
  it('should_postOnceWithDryRunTrueAndAGeneratedId_when_previewing', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    const result = await draftCall(client, { routineId: ROUTINE, performedOn: '2026-09-30', note: 'my note' })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(1)
    const url = new URL(sent[0]?.url ?? '')
    expect(url.pathname).toBe(FROM_ROUTINE_PATH)
    expect([...url.searchParams.entries()]).toEqual([['dryRun', 'true']])
    const body = sent[0]?.body as { id: string }
    expect(body.id).toMatch(UUIDV7)
    expect(body).toEqual({ id: body.id, performedOn: '2026-09-30', note: 'my note' })
  })

  it('should_sendOnlyRoutineIdAndDraftRequest_neverStrippingArrays', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    await draftCall(client, { routineId: ROUTINE })
    // Then
    const sent = posts()
    expect(sent).toHaveLength(1)
    const url = new URL(sent[0]?.url ?? '')
    expect(url.pathname).toBe(FROM_ROUTINE_PATH)
    const body = sent[0]?.body as Record<string, unknown>
    expect(body).not.toHaveProperty('exercises')
    expect(body).not.toHaveProperty('targetSetReps')
    expect(body).not.toHaveProperty('targetSetWeightsKg')
  })

  it('should_showTheServerDraftAndACopyableFollowUp_when_previewing', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    const text = textOf(await draftCall(client, { routineId: ROUTINE }))
    // Then
    const id = (posts()[0]?.body as { id: string }).id
    expect(text.startsWith('Preview — nothing has been saved (composed by the server).')).toBe(true)
    expect(text).toContain(DRAFT_NOTE)
    expect(text).toContain('Bench Press')
    expect(text).toContain('5 x 90 kg')
    expect(text.trimEnd().endsWith(`call create_session_from_routine again with the same arguments plus dryRun: false, id: "${id}"`)).toBe(true)
  })

  it('should_sendTheSuppliedId_when_previewing', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    const text = textOf(await draftCall(client, { routineId: ROUTINE, id: CHOSEN_ID }))
    // Then
    expect((posts()[0]?.body as { id: string }).id).toBe(CHOSEN_ID)
    expect(text).toContain(`id: "${CHOSEN_ID}"`)
  })

  it('should_resolveThePlaceBeforeThePost_when_givenByName', async () => {
    // Given
    const { client, fetchFn, posts } = await routineSetup()
    // When
    await draftCall(client, { routineId: ROUTINE, place: 'Home gym' })
    // Then
    expect(fetchFn.mock.calls.map(([, init]) => init?.method)).toEqual(['GET', 'POST'])
    expect((posts()[0]?.body as { placeId: string }).placeId).toBe(HOME)
  })

  it('should_sendThePlaceId_when_givenById', async () => {
    // Given
    const { client, posts, requested } = await routineSetup()
    // When
    await draftCall(client, { routineId: ROUTINE, placeId: HOME })
    // Then
    expect(requested().some((u) => u.includes('/places'))).toBe(false)
    expect((posts()[0]?.body as { placeId: string }).placeId).toBe(HOME)
  })
})

describe('create_session_from_routine confirmation', () => {
  it('should_postOnceWithDryRunFalseAndThePreviewedId_when_confirming', async () => {
    // Given
    const { client, posts } = await routineSetup()
    const preview = textOf(await draftCall(client, { routineId: ROUTINE }))
    const id = /id: "([^"]+)"/.exec(preview)?.[1] ?? ''
    // When
    const result = await draftCall(client, { routineId: ROUTINE, dryRun: false, id })
    // Then
    expect(result.isError).not.toBe(true)
    const sent = posts()
    expect(sent).toHaveLength(2)
    expect(sent[1]?.url).toContain('dryRun=false')
    expect(new URL(sent[1]?.url ?? '').searchParams.get('dryRun')).toBe('false')
    expect((sent[1]?.body as { id: string }).id).toBe(id)
    expect((sent[0]?.body as { id: string }).id).toBe(id)
    expect(textOf(result).startsWith('Saved.')).toBe(true)
    expect(textOf(result)).toContain(DRAFT_NOTE)
  })

  it('should_generateAnId_when_confirmingWithoutOne', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    await draftCall(client, { routineId: ROUTINE, dryRun: false })
    // Then
    expect((posts()[0]?.body as { id: string }).id).toMatch(UUIDV7)
  })

  it('should_neverEmitAnyQueryKeyButDryRun_when_previewingOrConfirming', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    await draftCall(client, { routineId: ROUTINE, id: CHOSEN_ID })
    await draftCall(client, { routineId: ROUTINE, id: CHOSEN_ID, dryRun: false })
    // Then
    const raw = posts().map((p) => (p.url.split('?')[1] ?? ''))
    expect(raw).toEqual(['dryRun=true', 'dryRun=false'])
  })

  it('should_reportADuplicate_when_theSameConfirmIsRepeated', async () => {
    // Given
    const { client } = await routineSetup()
    const args = { routineId: ROUTINE, id: CHOSEN_ID, dryRun: false }
    // When
    const first = await draftCall(client, args)
    const second = await draftCall(client, args)
    // Then
    expect(first.isError).not.toBe(true)
    expect(second.isError).toBe(true)
    expect(textOf(second)).toContain('already exists')
  })

  it('should_neverRetry_when_theServerFails', async () => {
    // Given
    const { client, posts } = await routineSetup(true, () => json({}, 503))
    // When
    const result = await draftCall(client, { routineId: ROUTINE, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(posts()).toHaveLength(1)
  })
})

describe('create_session_from_routine failure handling', () => {
  it('should_sendNoPost_when_thePlaceIsAmbiguous', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    const result = await draftCall(client, { routineId: ROUTINE, place: 'Office', dryRun: false })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(0)
    expect(textOf(result)).toContain('Several places are named "Office"')
    expect(textOf(result)).toContain('Nothing has been saved')
  })

  it('should_reportThePlacesScope_when_theLookupIsForbidden', async () => {
    // Given
    const { client, posts } = await routineSetup(true, () => json({}, 403))
    // When
    const result = await draftCall(client, { routineId: ROUTINE, place: 'Home gym' })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('places:read')
    expect(posts()).toHaveLength(0)
  })

  it('should_reportTheWriteScope_when_thePostIsForbidden', async () => {
    // Given
    const { client } = await routineSetup(true, () => json({}, 403))
    // When
    const result = await draftCall(client, { routineId: ROUTINE })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('sessions:write')
  })

  it('should_saySoWithoutRawJson_when_theRoutineIsNotFound', async () => {
    // Given
    const { client } = await routineSetup(true, () => json({ detail: 'no routine' }, 404))
    // When
    const result = await draftCall(client, { routineId: ROUTINE })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('Not found')
  })

  it('should_rejectBadInputWithZeroFetch_when_theSchemaIsBroken', async () => {
    // Given
    const { client, fetchFn } = await routineSetup()
    // When
    const results = await Promise.all([
      rejected(client, 'create_session_from_routine', {}),
      rejected(client, 'create_session_from_routine', { routineId: 'nope' }),
      rejected(client, 'create_session_from_routine', { routineId: ROUTINE, id: 'nope' }),
      rejected(client, 'create_session_from_routine', { routineId: ROUTINE, performedOn: '2026-02-30' }),
      rejected(client, 'create_session_from_routine', { routineId: ROUTINE, note: 'x'.repeat(2001) }),
      rejected(client, 'create_session_from_routine', { routineId: ROUTINE, placeId: HOME, place: 'Home gym' }),
      rejected(client, 'create_session_from_routine', { routineId: ROUTINE, dryrun: false }),
    ])
    // Then
    expect(results).toEqual(results.map(() => true))
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_rejectAPlaceNameWithZeroFetch_when_placesReadIsAbsent', async () => {
    // Given
    const { client, fetchFn } = await routineSetup(false)
    // When
    const byName = await rejected(client, 'create_session_from_routine', { routineId: ROUTINE, place: 'Home gym' })
    const listed = await client.listTools()
    // Then
    expect(byName).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
    expect(JSON.stringify(listed.tools[0]?.inputSchema)).not.toContain('"place"')
  })

  it('should_acceptANoteOfExactlyTheLimit_when_previewing', async () => {
    // Given
    const { client, posts } = await routineSetup()
    // When
    const result = await draftCall(client, { routineId: ROUTINE, note: 'x'.repeat(2000) })
    // Then
    expect(result.isError).not.toBe(true)
    expect(posts()).toHaveLength(1)
  })
})

const SESSION_ID = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4c01'
const SESSION_PATH = `/api/v1/workout-sessions/${SESSION_ID}`

const draftSession = (version: number, status = 'DRAFT') => ({
  id: SESSION_ID,
  performedOn: '2026-09-29',
  status,
  version,
  exercises: [
    { exerciseId: BENCH, customName: 'Bench Press', sets: [{ setIndex: 0, reps: 5, weightKg: 100 }] },
    { exerciseId: PLANK, customName: 'Plank', sets: [{ setIndex: 0, durationSeconds: 60 }] },
  ],
})

/** Serves the queued GET bodies in order (the last repeats); every POST is answered by `post`. */
function completeApi(gets: (Response | (() => Response))[], post: () => Response = () => json({ ...draftSession(5, 'COMPLETED'), completedAt: '2026-09-29T11:00:00Z', perceivedEffort: 8 })): Responder {
  let n = 0
  return (_url, init) => {
    if (init?.method === 'POST') return post()
    const next = gets[Math.min(n++, gets.length - 1)]
    return typeof next === 'function' ? next() : (next as Response).clone()
  }
}

const completeSetup = (respond: Responder) =>
  harness((server, client) => { registerCompleteWorkoutSession(server, client) }, respond)

const completeCall = (client: Awaited<ReturnType<typeof completeSetup>>['client'], args: Record<string, unknown>) =>
  client.callTool({ name: 'complete_workout_session', arguments: args })

const methods = (fetchFn: Awaited<ReturnType<typeof completeSetup>>['fetchFn']) => fetchFn.mock.calls.map(([, init]) => init?.method)

describe('complete_workout_session preview', () => {
  it('should_readTheSessionAndPostNothing_when_previewing', async () => {
    // Given
    const { client, fetchFn, posts } = await completeSetup(completeApi([json(draftSession(3))]))
    // When
    const result = await completeCall(client, { id: SESSION_ID })
    // Then
    expect(result.isError).not.toBe(true)
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(new URL(fetchFn.mock.calls[0]?.[0] ?? '').pathname).toBe(SESSION_PATH)
    expect(posts()).toHaveLength(0)
  })

  it('should_showDateStatusVersionAndExerciseCount_when_previewing', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json(draftSession(3))]))
    // When
    const text = textOf(await completeCall(client, { id: SESSION_ID, perceivedEffort: 8 }))
    // Then
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('2026-09-29')
    expect(text).toContain('DRAFT')
    expect(text).toContain('version 3')
    expect(text).toContain('2 exercises')
    expect(text).toContain('Perceived effort: 8')
    expect(text).toContain("Completing sets its completion time to the server's clock.")
    expect(text.trimEnd().endsWith('call complete_workout_session again with the same arguments plus dryRun: false and expectedVersion: 3')).toBe(true)
  })

  it('should_sayCompletingIsNotPossibleAndOfferNoFollowUp_when_alreadyCompleted', async () => {
    // Given
    const { client, posts } = await completeSetup(completeApi([json(draftSession(4, 'COMPLETED'))]))
    // When
    const text = textOf(await completeCall(client, { id: SESSION_ID }))
    // Then
    expect(text).toContain('already COMPLETED')
    expect(text).toContain('not possible')
    expect(text).not.toContain('dryRun: false')
    expect(posts()).toHaveLength(0)
  })

  it('should_leaveTheEffortLineOut_when_noneIsGiven', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json(draftSession(3))]))
    // When
    const text = textOf(await completeCall(client, { id: SESSION_ID }))
    // Then
    expect(text).not.toContain('Perceived effort')
  })

  it('should_reportTheReadScope_when_theReadIsForbidden', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json({}, 403)]))
    // When
    const result = await completeCall(client, { id: SESSION_ID })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('sessions:read')
  })

  it('should_saySoWithoutRawJson_when_theSessionIsNotFound', async () => {
    // Given
    const { client, posts } = await completeSetup(completeApi([json({}, 404)]))
    // When
    const result = await completeCall(client, { id: SESSION_ID })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('Not found')
    expect(posts()).toHaveLength(0)
  })
})

describe('complete_workout_session confirmation', () => {
  it('should_postWithExpectedVersionAndNoRead_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await completeSetup(completeApi([json(draftSession(3))]))
    // When
    const result = await completeCall(client, { id: SESSION_ID, perceivedEffort: 8, dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).not.toBe(true)
    expect(methods(fetchFn)).toEqual(['POST'])
    const sent = posts()
    expect(new URL(sent[0]?.url ?? '').pathname).toBe(`${SESSION_PATH}/complete`)
    expect(sent[0]?.headers['if-match']).toBe('3')
    expect(sent[0]?.body).toEqual({ perceivedEffort: 8 })
  })

  it('should_sendAnEmptyBody_when_noEffortIsGiven', async () => {
    // Given
    const { client, posts } = await completeSetup(completeApi([json(draftSession(2))]))
    // When
    await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 2 })
    // Then
    expect(posts()[0]?.body).toEqual({})
    expect(posts()[0]?.headers['if-match']).toBe('2')
  })

  it('should_formatTheServerResponse_when_completed', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json(draftSession(4))]))
    // When
    const text = textOf(await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 4 }))
    // Then
    expect(text.startsWith('Saved.')).toBe(true)
    expect(text).toContain('COMPLETED')
    expect(text).toContain('effort: 8')
    expect(text).toContain('Version 5.')
  })

  it('should_writeNothingMore_when_confirmMeets409', async () => {
    // Given
    const stale = () => json({ code: 'VERSION_CONFLICT' }, 409)
    const { client, fetchFn, posts } = await completeSetup(completeApi([json(draftSession(5))], stale))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(methods(fetchFn)).toEqual(['POST', 'GET'])
    expect(posts()).toHaveLength(1)
    expect(textOf(result)).toBe('The session changed since it was previewed; nothing was written. It is now DRAFT, version 5. Preview again before confirming.')
  })

  it('should_stillSayNothingWasWritten_when_theDiagnosticReadFails', async () => {
    // Given
    const stale = () => json({ code: 'VERSION_CONFLICT' }, 409)
    const { client, fetchFn } = await completeSetup(completeApi([json({}, 404)], stale))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(methods(fetchFn)).toEqual(['POST', 'GET'])
    expect(textOf(result)).toContain('nothing was written')
    expect(textOf(result)).not.toContain('It is now')
  })

  it('should_notAppendACurrentState_when_theConflictIsNotAVersionConflict', async () => {
    // Given
    const { client, fetchFn } = await completeSetup(completeApi([json(draftSession(4))], () => json({ code: 'OTHER', detail: 'busy' }, 409)))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(methods(fetchFn)).toEqual(['POST'])
    expect(textOf(result)).toContain('busy')
  })

  it('should_showTheServerDetail_when_theSessionIsAlreadyCompleted', async () => {
    // Given
    const refused = () => json({ code: 'BUSINESS_RULE_VIOLATION', detail: 'Session is already completed' }, 422)
    const { client, posts } = await completeSetup(completeApi([json(draftSession(4))], refused))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('Session is already completed')
    expect(posts()).toHaveLength(1)
  })

  it('should_neverRetry_when_thePostFails', async () => {
    // Given
    const { client, fetchFn } = await completeSetup(completeApi([json(draftSession(4))], () => json({}, 503)))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
    expect(methods(fetchFn)).toEqual(['POST'])
  })

  it('should_reportTheWriteScope_when_thePostIsForbidden', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json(draftSession(4))], () => json({}, 403)))
    // When
    const result = await completeCall(client, { id: SESSION_ID, dryRun: false, expectedVersion: 4 })
    // Then
    expect(textOf(result)).toContain('sessions:write')
  })

  it('should_refuseAndSendNothing_when_confirmLacksExpectedVersion', async () => {
    // Given
    const { client, fetchFn } = await completeSetup(completeApi([json(draftSession(3))]))
    // When
    const refused = await rejected(client, 'complete_workout_session', { id: SESSION_ID, dryRun: false })
    // Then
    expect(refused).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_offerNoConfirm_when_previewHasNoVersion', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json({ ...draftSession(1), version: undefined })]))
    // When
    const text = textOf(await completeCall(client, { id: SESSION_ID }))
    // Then
    expect(text).toContain('did not report a version')
    expect(text).not.toContain('dryRun: false')
  })
})

describe('complete_workout_session input', () => {
  it('should_rejectInvalidInputWithZeroFetch_when_idOrEffortIsWrong', async () => {
    // Given
    const { client, fetchFn } = await completeSetup(completeApi([json(draftSession(1))]))
    // When
    const results = await Promise.all([
      rejected(client, 'complete_workout_session', {}),
      rejected(client, 'complete_workout_session', { id: 'nope' }),
      rejected(client, 'complete_workout_session', { id: SESSION_ID, perceivedEffort: 0 }),
      rejected(client, 'complete_workout_session', { id: SESSION_ID, perceivedEffort: 11 }),
      rejected(client, 'complete_workout_session', { id: SESSION_ID, perceivedEffort: 7.5 }),
      rejected(client, 'complete_workout_session', { id: SESSION_ID, completedAt: '2026-09-29T11:00:00Z' }),
      rejected(client, 'complete_workout_session', { id: SESSION_ID, dryRun: 'false' }),
    ])
    // Then
    expect(results).toEqual(results.map(() => true))
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_acceptTheEffortBounds_when_previewing', async () => {
    // Given
    const { client } = await completeSetup(completeApi([json(draftSession(1))]))
    // When
    const low = await completeCall(client, { id: SESSION_ID, perceivedEffort: 1 })
    const high = await completeCall(client, { id: SESSION_ID, perceivedEffort: 10 })
    // Then
    expect(low.isError).not.toBe(true)
    expect(high.isError).not.toBe(true)
  })
})

describe('complete_workout_session handler guard', () => {
  it('should_sendNothing_when_handlerGetsConfirmWithoutVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler(registerCompleteWorkoutSession)
    // When
    const result = await handler({ id: CHOSEN_ID, dryRun: false })
    // Then
    expect((result as { isError?: boolean }).isError).toBe(true)
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})
