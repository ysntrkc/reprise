import { describe, expect, it, vi } from 'vitest'
import { RepriseClient } from '../client/RepriseClient.js'
import { ApiError } from '../client/errors.js'
import * as z from 'zod/v4'
import { setup, textOf } from '../testing/harness.js'
import {
  confirmCall,
  EXPECTED_VERSION_MESSAGE,
  expectedVersionField,
  isVersionConflict,
  missingVersion,
  registerVersionedDelete,
  requireExpectedVersion,
  routineStale,
  sessionStale,
  staleResult,
  staleRoutineResult,
  staleVersionResult,
  versionNow,
} from './confirm.js'
import { errorResult, textResult } from './results.js'

const BASE = new URL('http://localhost:8080/api/v1')
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } })

function clientAnswering(...responses: Response[]) {
  const fn = vi.fn<typeof fetch>()
  for (const r of responses) fn.mockResolvedValueOnce(r)
  return new RepriseClient(BASE, 'rpr_live_secret', fn, () => Date.parse('2026-09-29T12:00:00Z'))
}

async function apiErrorFor(status: number, code: string): Promise<unknown> {
  const client = clientAnswering(json({ code }, status))
  try {
    await client.post('/x', {})
  } catch (e) {
    return e
  }
  throw new Error('expected rejection')
}

describe('confirmCall', () => {
  it('should_nameToolVerbAndVersion_when_built', () => {
    // Given / When / Then
    expect(confirmCall('update_workout_session', 'apply', 7)).toBe(
      'To apply it, call update_workout_session again with the same arguments plus dryRun: false and expectedVersion: 7',
    )
  })
})

describe('staleVersionResult', () => {
  it('should_sayNothingWrittenAndCurrentState_when_diagnosticReadSucceeds', async () => {
    // Given
    const client = clientAnswering(json({ status: 'COMPLETED', version: 9 }))
    // When
    const result = await staleVersionResult(client, 'S')
    // Then
    expect(result.isError).toBe(true)
    expect(result.content).toEqual([
      {
        type: 'text',
        text: 'The session changed since it was previewed; nothing was written. It is now COMPLETED, version 9. Preview again before confirming.',
      },
    ])
  })

  it('should_giveTheLeadAlone_when_diagnosticReadFails', async () => {
    // Given
    const client = clientAnswering(json({}, 404))
    // When
    const result = await staleVersionResult(client, 'S')
    // Then
    expect(result.isError).toBe(true)
    expect(result.content).toEqual([{ type: 'text', text: 'The session changed since it was previewed; nothing was written. Preview again before confirming.' }])
  })
})

describe('isVersionConflict', () => {
  it('should_detectOnlyVersionConflict_when_classifying', async () => {
    // Given / When / Then
    expect(isVersionConflict(await apiErrorFor(409, 'VERSION_CONFLICT'))).toBe(true)
    expect(isVersionConflict(await apiErrorFor(409, 'DUPLICATE_RESOURCE'))).toBe(false)
    expect(isVersionConflict(await apiErrorFor(404, 'NOT_FOUND'))).toBe(false)
    expect(isVersionConflict(new Error('boom'))).toBe(false)
    expect(await apiErrorFor(409, 'VERSION_CONFLICT')).toBeInstanceOf(ApiError)
  })
})

describe('missingVersion', () => {
  it('should_returnAnErrorResult_when_confirmingWithoutAVersion', () => {
    // Given / When
    const result = missingVersion({ dryRun: false })
    // Then
    expect(result).toEqual({ content: [{ type: 'text', text: EXPECTED_VERSION_MESSAGE }], isError: true })
  })

  it('should_returnNothing_when_previewingOrVersioned', () => {
    // Given / When / Then
    expect(missingVersion({ dryRun: true })).toBeUndefined()
    expect(missingVersion({ dryRun: false, expectedVersion: 0 })).toBeUndefined()
  })
})

describe('staleRoutineResult and routineStale', () => {
  const R = '01923f11-7000-7000-8000-000000000001'

  it('should_nameTheNewVersion_when_aRoutineConfirmIsStale', async () => {
    // Given: the routine is now at version 7
    const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response(JSON.stringify({ id: R, version: 7 }), { status: 200 })))
    const client = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', fetchFn)
    // When
    const result = await staleRoutineResult(client, R)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The routine changed since it was previewed; nothing was written. It is now version 7. Preview again before confirming.')
    expect((fetchFn.mock.calls[0]?.[0] as URL | undefined)?.href).toContain(`/routines/${R}`)
  })

  it('should_keepTheLeadOnly_when_theDiagnosticRoutineReadFails', async () => {
    // Given
    const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response('{}', { status: 500 })))
    const client = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', fetchFn)
    // When
    const result = await staleRoutineResult(client, R)
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('The routine changed since it was previewed; nothing was written. Preview again before confirming.')
  })

  it('should_reportUnknownVersion_when_routineStaleHasNone', () => {
    // When / Then
    expect(textOf(routineStale(undefined))).toContain('It is now version unknown.')
  })
})

describe('sessionStale', () => {
  it('should_namePlainStatusAndVersion_when_known', () => {
    // Given / When
    const result = sessionStale({ status: 'DRAFT', version: 3 })
    // Then
    expect(result.isError).toBe(true)
    expect(result.content).toEqual([
      { type: 'text', text: 'The session changed since it was previewed; nothing was written. It is now DRAFT, version 3. Preview again before confirming.' },
    ])
  })

  it('should_fallBackToUnknown_when_statusAndVersionAreMissing', () => {
    // Given / When
    const result = sessionStale({})
    // Then
    expect(result.content).toEqual([
      { type: 'text', text: 'The session changed since it was previewed; nothing was written. It is now in an unknown status, version unknown. Preview again before confirming.' },
    ])
  })
})

describe('staleResult', () => {
  it('should_describeTheRowFromOneRead_when_theDiagnosticReadSucceeds', async () => {
    // Given
    const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(json({ version: 4 })))
    const client = new RepriseClient(BASE, 'tok', fetchFn)
    // When
    const result = await staleResult(client, '/exercises/E', 'The exercise changed.', versionNow)
    // Then
    expect(result).toEqual(errorResult('The exercise changed. It is now version 4. Preview again before confirming.'))
    expect(fetchFn).toHaveBeenCalledTimes(1)
    expect((fetchFn.mock.calls[0]?.[0] as URL | undefined)?.href).toBe('http://localhost:8080/api/v1/exercises/E')
  })

  it('should_giveTheLeadAlone_when_theDiagnosticReadFails', async () => {
    // Given
    const client = clientAnswering(json({}, 404))
    // When
    const result = await staleResult(client, '/exercises/E', 'The exercise changed.', versionNow)
    // Then
    expect(result).toEqual(errorResult('The exercise changed. Preview again before confirming.'))
  })

  it('should_sayUnknown_when_theRowHasNoVersion', () => {
    // Given / When / Then
    expect(versionNow({})).toBe('It is now version unknown.')
  })
})

describe('registerVersionedDelete', () => {
  const W = '01923f11-7000-7000-8000-000000000009'
  const schema = z
    .strictObject({ id: z.string(), dryRun: z.boolean().default(true), expectedVersion: expectedVersionField })
    .refine(requireExpectedVersion, EXPECTED_VERSION_MESSAGE)

  function register(respond: (url: string, init?: RequestInit) => Response, refusal?: (err: unknown) => ReturnType<typeof errorResult> | undefined) {
    const stale = vi.fn(() => Promise.resolve(errorResult('stale')))
    const harness = setup(
      (server, api) =>
        registerVersionedDelete(server, api, {
          name: 'delete_widget',
          title: 'Delete widget',
          description: 'Deletes a widget.',
          inputSchema: schema,
          noun: 'widget',
          collection: '/widgets',
          scope: 'widgets:write',
          readScope: 'widgets:read',
          id: (a) => a.id,
          preview: (row: { version?: number }) => textResult(`Preview of version ${String(row.version)}`),
          stale,
          ...(refusal === undefined ? {} : { refusal }),
        }),
      respond,
    )
    return { harness, stale }
  }

  it('should_readAndShowTheToolsPreview_when_dryRun', async () => {
    // Given
    const { harness } = register(() => json({ version: 3 }))
    const { client, requested, posts } = await harness
    // When
    const result = await client.callTool({ name: 'delete_widget', arguments: { id: W } })
    // Then
    expect(textOf(result)).toBe('Preview of version 3')
    expect(requested()).toEqual([`http://localhost:8080/api/v1/widgets/${W}`])
    expect(posts()).toHaveLength(0)
  })

  it('should_sendOneDeleteWithIfMatch_when_confirmed', async () => {
    // Given
    const { harness } = register(() => new Response(null, { status: 204 }))
    const { client, posts } = await harness
    // When
    const result = await client.callTool({ name: 'delete_widget', arguments: { id: W, dryRun: false, expectedVersion: 3 } })
    // Then
    expect(textOf(result)).toBe(`Deleted widget ${W}. The Reprise app removes it after its next sync.`)
    expect(posts()).toHaveLength(1)
    expect(posts()[0]?.method).toBe('DELETE')
    expect(posts()[0]?.headers['if-match']).toBe('3')
  })

  it('should_sayThisCallDeletedNothing_when_theRecordIsGone', async () => {
    // Given
    const { harness } = register(() => json({ code: 'NOT_FOUND' }, 404))
    const { client, posts } = await harness
    // When
    const result = await client.callTool({ name: 'delete_widget', arguments: { id: W, dryRun: false, expectedVersion: 3 } })
    // Then
    expect(result.isError).toBe(true)
    expect(textOf(result)).toBe('Not found, or not visible to this account. This call deleted nothing; if an earlier confirm timed out, the widget may already be gone.')
    expect(posts()).toHaveLength(1)
  })

  it('should_reportStaleWithoutRetrying_when_theVersionConflicts', async () => {
    // Given
    const { harness, stale } = register(() => json({ code: 'VERSION_CONFLICT' }, 409))
    const { client, posts } = await harness
    // When
    const result = await client.callTool({ name: 'delete_widget', arguments: { id: W, dryRun: false, expectedVersion: 3 } })
    // Then
    expect(textOf(result)).toBe('stale')
    expect(stale).toHaveBeenCalledTimes(1)
    expect(posts()).toHaveLength(1)
  })

  it('should_preferTheToolsRefusal_when_itClassifiesTheFailure', async () => {
    // Given
    const { harness } = register(() => json({ code: 'VERSION_CONFLICT' }, 409), () => errorResult('refused'))
    const { client } = await harness
    // When
    const result = await client.callTool({ name: 'delete_widget', arguments: { id: W, dryRun: false, expectedVersion: 3 } })
    // Then
    expect(textOf(result)).toBe('refused')
  })

  it('should_nameTheScope_when_theReadOrTheDeleteFails', async () => {
    // Given
    const { harness } = register(() => json({}, 403))
    const { client } = await harness
    // When
    const read = await client.callTool({ name: 'delete_widget', arguments: { id: W } })
    const write = await client.callTool({ name: 'delete_widget', arguments: { id: W, dryRun: false, expectedVersion: 3 } })
    // Then
    expect(textOf(read)).toContain('(widgets:read)')
    expect(textOf(write)).toContain('(widgets:write)')
  })
})
