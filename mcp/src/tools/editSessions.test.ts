import { describe, expect, it } from 'vitest'
import { EXPECTED_VERSION_MESSAGE, NO_VERSION_TEXT } from './confirm.js'
import { rejected, setup as harness, stubHandler, textOf } from '../testing/harness.js'
import { registerDeleteWorkoutSession, registerUpdateWorkoutSession } from './editSessions.js'

const S = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d01'
const HOME = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d02'
const GYM = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d03'
const GYM2 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d04'
const GYM3 = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4d05'
const PATH = `/api/v1/workout-sessions/${S}`

const PLACES = [{ id: HOME, name: 'Home gym' }, { id: GYM, name: 'Gym' }, { id: GYM2, name: 'Office' }, { id: GYM3, name: 'Office' }]
const session = (version: number | null = 4) => ({
  id: S, performedOn: '2026-09-28', status: 'COMPLETED', ...(version === null ? {} : { version }), placeId: HOME, note: 'old', perceivedEffort: 6, startedAt: '2026-09-29T08:00:00Z',
})

type Responder = (url: string, init?: RequestInit) => Response
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

interface Overrides { get?: () => Response; patch?: () => Response }
const api = (o: Overrides = {}): Responder => (url, init) => {
  if (init?.method === 'PATCH') return (o.patch ?? (() => json({ ...session(5), note: 'new' })))()
  if (new URL(url).pathname.endsWith('/places')) return json(PLACES)
  return (o.get ?? (() => json(session())))()
}

const setup = (respond: Responder = api()) => harness((server, client) => { registerUpdateWorkoutSession(server, client, true) }, respond)
type Setup = Awaited<ReturnType<typeof setup>>
const call = (client: Setup['client'], args: Record<string, unknown>) => client.callTool({ name: 'update_workout_session', arguments: args })
const methods = (fetchFn: Setup['fetchFn']) => fetchFn.mock.calls.map(([, init]) => init?.method ?? 'GET')

describe('update_workout_session preview', () => {
  it('should_readOnlyAndShowCurrentToNew_when_previewing', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const text = textOf(await call(client, { id: S, note: 'new', perceivedEffort: 8 }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('Note: old → new')
    expect(text).toContain('Perceived effort: 6 → 8')
    expect(text).toContain('version 4')
    expect(text.trimEnd().endsWith('call update_workout_session again with the same arguments plus dryRun: false and expectedVersion: 4')).toBe(true)
  })

  it('should_markUnchanged_when_valueAlreadyMatches', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { id: S, note: 'old' }))
    // Then
    expect(text).toContain('Note: old (unchanged)')
    expect(text).toContain('Nothing would change.')
    expect(text).toContain('dryRun: false and expectedVersion: 4')
  })

  it('should_markUnchanged_when_startedAtIsSameInstant', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { id: S, startedAt: '2026-09-29T11:00:00+03:00' }))
    // Then
    expect(text).toContain('(unchanged)')
    expect(text).toContain('Nothing would change.')
  })

  it('should_markUnchanged_when_placeAlreadyMatches', async () => {
    // Given
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { id: S, placeId: HOME }))
    // Then
    expect(text).toContain(`Place: ${HOME} (unchanged)`)
    expect(text).toContain('Nothing would change.')
  })

  it('should_offerNoConfirm_when_previewHasNoVersion', async () => {
    // Given
    const { client } = await setup(api({ get: () => json(session(null)) }))
    // When
    const text = textOf(await call(client, { id: S, note: 'new' }))
    // Then
    expect(text).toContain('cannot be changed safely')
    expect(text).not.toContain('dryRun: false')
  })

  it('should_nameReadScope_when_previewReadIs403', async () => {
    // Given
    const { client } = await setup(api({ get: () => json({ code: 'INSUFFICIENT_SCOPE' }, 403) }))
    // When
    const result = await call(client, { id: S, note: 'new' })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('sessions:read')
  })
})

describe('update_workout_session confirmation', () => {
  it('should_patchOnlyNamedFieldsWithIfMatchAndNoRead_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    const result = await call(client, { id: S, note: 'new', dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH'])
    expect(new URL(posts()[0]?.url ?? '').pathname).toBe(PATH)
    expect(posts()[0]?.body).toEqual({ note: 'new' })
    expect(posts()[0]?.headers['if-match']).toBe('4')
    expect(textOf(result).startsWith('Saved.')).toBe(true)
    expect(textOf(result)).toContain('Version 5.')
  })

  it('should_resolvePlaceNameToPlaceId_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setup()
    // When
    await call(client, { id: S, place: 'gym ', dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['GET', 'PATCH'])
    expect(posts()[0]?.body).toEqual({ placeId: GYM })
  })

  it('should_sendNoPatch_when_placeIsAmbiguous', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const text = textOf(await call(client, { id: S, place: 'Office', dryRun: false, expectedVersion: 4 }))
    // Then
    expect(text).toContain('Several places are named "Office"')
    expect(posts()).toHaveLength(0)
  })

  it('should_writeNothingMore_when_confirmMeets409', async () => {
    // Given
    let reads = 0
    const respond = api({ patch: () => json({ code: 'VERSION_CONFLICT' }, 409), get: () => { reads++; return json(session(6)) } })
    const { client, fetchFn } = await setup(respond)
    // When
    const result = await call(client, { id: S, note: 'new', dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['PATCH', 'GET'])
    expect(reads).toBe(1)
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('version 6')
  })

  it('should_useWriteWording_when_patchFailsWith502', async () => {
    // Given
    const { client } = await setup(api({ patch: () => json({}, 502) }))
    // When
    const result = await call(client, { id: S, note: 'new', dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
  })
})

describe('update_workout_session all fields', () => {
  const all = { id: S, performedOn: '2026-10-01', placeId: GYM, startedAt: '2026-10-01T08:00:00Z', durationSeconds: 3600, perceivedEffort: 7, note: 'felt good' }

  it('should_sendEveryNamedFieldAndNothingElse_when_confirmingAllFields', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    const preview = textOf(await call(client, all))
    await call(client, { ...all, dryRun: false, expectedVersion: 4 })
    // Then
    expect(preview).toContain('Date: 2026-09-28 → 2026-10-01')
    expect(preview).toContain('Duration (s): (none) → 3600')
    expect(posts()[0]?.body).toEqual({ performedOn: '2026-10-01', placeId: GYM, startedAt: '2026-10-01T08:00:00Z', durationSeconds: 3600, perceivedEffort: 7, note: 'felt good' })
  })
})

describe('handler guard wiring', () => {
  it('should_sendNothing_when_handlerGetsConfirmWithoutVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler((s, c) => { registerUpdateWorkoutSession(s, c, true) })
    // When
    const result = await handler({ id: S, note: 'x', dryRun: false })
    // Then
    expect((result as { isError?: boolean }).isError).toBe(true)
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_sendNothing_when_deleteHandlerGetsConfirmWithoutVersion', async () => {
    // Given
    const { handler, fetchFn } = stubHandler(registerDeleteWorkoutSession)
    // When
    const result = await handler({ id: S, dryRun: false })
    // Then
    expect((result as { isError?: boolean }).isError).toBe(true)
    expect(textOf(result)).toBe(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })
})

const deleteSession = (version: number | null = 4) => ({
  id: S, performedOn: '2026-09-28', status: 'COMPLETED', ...(version === null ? {} : { version }), placeId: HOME,
  exercises: [{ sets: [{}, {}, {}] }, { sets: [{}, {}] }],
})

interface DeleteOverrides { get?: () => Response; del?: () => Response }
const deleteApi = (o: DeleteOverrides = {}): Responder => (_url, init) => {
  if (init?.method === 'DELETE') return (o.del ?? (() => new Response(null, { status: 204 })))()
  return (o.get ?? (() => json(deleteSession())))()
}
const setupDelete = (respond: Responder = deleteApi()) => harness((server, client) => { registerDeleteWorkoutSession(server, client) }, respond)
const callDelete = (client: Setup['client'], args: Record<string, unknown>) => client.callTool({ name: 'delete_workout_session', arguments: args })

describe('delete_workout_session', () => {
  it('should_showWhatGoesAndNoRestore_when_previewing', async () => {
    // Given
    const { client, fetchFn } = await setupDelete()
    // When
    const text = textOf(await callDelete(client, { id: S }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(text).toContain('Preview — nothing has been deleted.')
    for (const part of ['2026-09-28', 'COMPLETED', 'version 4', '2 exercises', '5 sets', `place ${HOME}`]) expect(text).toContain(part)
    expect(text).toContain('Deleting it removes the session with all its exercises and sets. Nothing in Reprise can restore it.')
    expect(text.trimEnd().endsWith('call delete_workout_session again with the same arguments plus dryRun: false and expectedVersion: 4')).toBe(true)
  })

  it('should_deleteWithIfMatchAndNoRead_when_confirming', async () => {
    // Given
    const { client, fetchFn, posts } = await setupDelete()
    // When
    const result = await callDelete(client, { id: S, dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE'])
    expect(posts()[0]?.headers['if-match']).toBe('4')
    expect(textOf(result)).toBe(`Deleted session ${S}. The Reprise app removes it after its next sync.`)
  })

  it('should_writeNothingMore_when_confirmMeets409', async () => {
    // Given
    const { client, fetchFn } = await setupDelete(deleteApi({ del: () => json({ code: 'VERSION_CONFLICT' }, 409), get: () => json(deleteSession(6)) }))
    // When
    const result = await callDelete(client, { id: S, dryRun: false, expectedVersion: 4 })
    // Then
    expect(methods(fetchFn)).toEqual(['DELETE', 'GET'])
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The session changed since it was previewed; nothing was written. It is now COMPLETED, version 6. Preview again before confirming.')
  })

  it('should_notClaimDeletion_when_confirmMeets404', async () => {
    // Given
    const { client } = await setupDelete(deleteApi({ del: () => json({}, 404) }))
    // When
    const result = await callDelete(client, { id: S, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Not found, or not visible to this account. This call deleted nothing; if an earlier confirm timed out, the session may already be gone.')
  })

  it('should_useWriteWording_when_deleteFailsWith503', async () => {
    // Given
    const { client } = await setupDelete(deleteApi({ del: () => json({}, 503) }))
    // When
    const result = await callDelete(client, { id: S, dryRun: false, expectedVersion: 4 })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not have been saved')
  })

  it('should_refuseAndSendNothing_when_confirmLacksExpectedVersion', async () => {
    // Given
    const { client, fetchFn } = await setupDelete()
    // When
    const outcome = await rejected(client, 'delete_workout_session', { id: S, dryRun: false })
    // Then
    expect(outcome).toBe(true)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_offerNoConfirm_when_previewHasNoVersion', async () => {
    // Given
    const { client } = await setupDelete(deleteApi({ get: () => json(deleteSession(null)) }))
    // When
    const text = textOf(await callDelete(client, { id: S }))
    // Then
    expect(text).toContain(NO_VERSION_TEXT)
    expect(text).not.toContain('dryRun: false')
  })
})

describe('update_workout_session clearing', () => {
  it('should_showCurrentToCleared_when_previewingAClear', async () => {
    // Given
    const { client, fetchFn } = await setup()
    // When
    const text = textOf(await call(client, { id: S, clearFields: ['note', 'placeId'] }))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(text).toContain('Note: old → (cleared)')
    expect(text).toContain(`Place: ${HOME} → (cleared)`)
  })

  it('should_sendClearFieldsOnce_when_confirmingAClear', async () => {
    // Given
    const { client, posts } = await setup()
    // When
    await call(client, { id: S, clearFields: ['note', 'note'], dryRun: false, expectedVersion: 4 })
    // Then
    expect(posts()[0]?.body).toEqual({ clearFields: ['note'] })
    expect(posts()[0]?.headers['if-match']).toBe('4')
  })

  it('should_markUnchanged_when_clearingAFieldThatIsAlreadyEmpty', async () => {
    // Given: the stub session has no durationSeconds
    const { client } = await setup()
    // When
    const text = textOf(await call(client, { id: S, clearFields: ['durationSeconds'] }))
    // Then
    expect(text).toContain('Duration (s): (none) (unchanged)')
  })
})
