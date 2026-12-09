import { describe, expect, it } from 'vitest'
import type { components } from '../api/types.js'
import { setup as harness, textOf } from '../testing/harness.js'
import { EXPECTED_VERSION_MESSAGE, NO_VERSION_TEXT } from './confirm.js'
import { registerEditSessionSets } from './editSets.js'
import { composeSetEdit } from './setEdit.js'

type Session = components['schemas']['WorkoutSessionResponse']

const S = '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4e01'
const NOW = Date.UTC(2026, 9, 2, 10, 0, 0)

const session = (version: number | null = 7, status: 'DRAFT' | 'COMPLETED' = 'COMPLETED'): Session => ({
  id: S, performedOn: '2026-09-28', status, startedAt: '2026-09-28T08:00:00Z', completedAt: '2026-09-28T09:00:00Z',
  ...(version === null ? {} : { version }),
  exercises: [
    {
      id: 'x1', customName: 'Bench', orderIndex: 0, kind: 'STRENGTH', targetSets: 2,
      sets: [
        { id: 's1', setIndex: 0, setType: 'WORKING', reps: 8, weightKg: 80, completed: true },
        { id: 's2', setIndex: 1, setType: 'WORKING', reps: 8, weightKg: 80, completed: true },
      ],
    },
  ],
})

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status })

interface State { current: Session; put?: () => Response }
const api = (s: State) => (_url: string, init?: RequestInit) =>
  init?.method === 'PUT' ? (s.put ?? (() => json({ ...session(9) })))() : json(s.current)

const setup = (s: State) => harness((server, client) => { registerEditSessionSets(server, client, () => NOW) }, api(s))
type Setup = Awaited<ReturnType<typeof setup>>
const call = (client: Setup['client'], args: Record<string, unknown>) => client.callTool({ name: 'edit_session_sets', arguments: args })
const methods = (fetchFn: Setup['fetchFn']) => fetchFn.mock.calls.map(([, init]) => init?.method ?? 'GET')

const change = { sessionId: S, changeSets: [{ exercise: 1, set: 1, reps: 10 }] }
const confirm = { ...change, dryRun: false, expectedVersion: 7 }
const STALE = 'The session changed since it was previewed; nothing was written. It is now COMPLETED, version 9. Preview again before confirming.'

describe('edit_session_sets preview', () => {
  it('should_readOnceAndShowChangeAndConfirm_when_previewing', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session() })
    // When
    const text = textOf(await call(client, change))
    // Then
    expect(methods(fetchFn)).toEqual(['GET'])
    expect(text).toContain('Preview — nothing has been changed.')
    expect(text).toContain('→')
    expect(text).toContain('expectedVersion: 7')
  })

  it('should_listProblemsAndSendNothing_when_aPositionDoesNotExist', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session() })
    // When
    const result = await call(client, { sessionId: S, changeSets: [{ exercise: 4, set: 1, reps: 5 }] })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('Exercise #4 does not exist')
    expect(textOf(result)).toContain('Nothing was sent.')
    expect(methods(fetchFn)).toEqual(['GET'])
  })

  it('should_refuseWithoutPut_when_aSetWouldEndWithBothRirAndRpe', async () => {
    // Given
    const withRir = session()
    withRir.exercises![0]!.sets![0]!.rir = 2
    const { client, fetchFn } = await setup({ current: withRir })
    // When
    const result = await call(client, { sessionId: S, changeSets: [{ exercise: 1, set: 1, rpe: 8 }], dryRun: false, expectedVersion: 7 })
    // Then
    expect(result.isError).toBe(true)
    expect(methods(fetchFn)).toEqual(['GET'])
  })

  it('should_offerNoConfirm_when_theServerReportsNoVersion', async () => {
    // Given
    const { client } = await setup({ current: session(null) })
    // When
    const text = textOf(await call(client, change))
    // Then
    expect(text).toContain(NO_VERSION_TEXT)
    expect(text).not.toContain('dryRun: false')
  })
})

describe('edit_session_sets confirm', () => {
  it('should_sendNothing_when_confirmingWithoutExpectedVersion', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session() })
    // When
    const result = await call(client, { ...change, dryRun: false })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain(EXPECTED_VERSION_MESSAGE)
    expect(fetchFn).not.toHaveBeenCalled()
  })

  it('should_refuseWithoutPut_when_theReadVersionIsNotTheExpectedOne', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session(9) })
    // When
    const result = await call(client, confirm)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe(STALE)
    expect(methods(fetchFn)).toEqual(['GET'])
  })

  it('should_putOnceWithIfMatchAndComposedBody_when_versionMatches', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session() })
    // When
    const result = await call(client, confirm)
    // Then
    expect(methods(fetchFn)).toEqual(['GET', 'PUT'])
    const [, init] = fetchFn.mock.calls[1]!
    expect(new Headers(init?.headers).get('If-Match')).toBe('7')
    const sent = JSON.parse(init?.body as string) as { exercises: { sets: unknown[] }[] }
    const expected = composeSetEdit({ session: session(), args: confirm, newId: () => 'unused', now: () => NOW })
    expect(sent.exercises[0]!.sets).toEqual(expected.exercises[0]!.sets)
    expect(textOf(result).startsWith('Saved.')).toBe(true)
    expect(textOf(result)).toContain('Version 9.')
  })

  it('should_readOnceMoreAndReportStale_when_putAnswers409', async () => {
    // Given
    const state: State = { current: session(), put: () => { state.current = session(11); return json({ code: 'VERSION_CONFLICT' }, 409) } }
    const { client, fetchFn } = await setup(state)
    // When
    const result = await call(client, confirm)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('It is now COMPLETED, version 11.')
    expect(methods(fetchFn)).toEqual(['GET', 'PUT', 'GET'])
  })

  it('should_neverRetry_when_putAnswers500', async () => {
    // Given
    const { client, fetchFn } = await setup({ current: session(), put: () => json({}, 500) })
    // When
    const result = await call(client, confirm)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toContain('may or may not')
    expect(methods(fetchFn).filter((m) => m === 'PUT')).toHaveLength(1)
  })

  it('should_reportTheFailureAndSendNoPut_when_theReadFails', async () => {
    // Given
    const { client, fetchFn } = await harness((server, c) => { registerEditSessionSets(server, c, () => NOW) }, () => json({}, 404))
    // When
    const result = await call(client, change)
    // Then
    expect(result.isError).toBe(true)
    expect(methods(fetchFn)).toEqual(['GET'])
  })
})
