import { describe, expect, it, vi } from 'vitest'
import { RepriseClient } from './RepriseClient.js'
import { ApiError } from './errors.js'

const BASE = new URL('http://localhost:8080/api/v1')
const TOKEN = 'rpr_live_secret'
const NOW = Date.parse('2026-09-29T12:00:00Z')

const json = (body: unknown, status = 200, headers: Record<string, string> = {}) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json', ...headers },
  })

function client(fetchImpl: typeof fetch) {
  return new RepriseClient(BASE, TOKEN, fetchImpl, () => NOW)
}

function fakeFetch(...responses: (Response | Error)[]) {
  const fn = vi.fn<typeof fetch>()
  for (const r of responses) {
    if (r instanceof Error) fn.mockRejectedValueOnce(r)
    else fn.mockResolvedValueOnce(r)
  }
  return fn
}

const urlOf = (fn: ReturnType<typeof fakeFetch>, i: number) => (fn.mock.calls[i]![0] as URL).href

async function failure(promise: Promise<unknown>): Promise<ApiError> {
  try {
    await promise
  } catch (e) {
    expect(e).toBeInstanceOf(ApiError)
    return e as ApiError
  }
  throw new Error('expected rejection')
}

describe('RepriseClient.get', () => {
  it('should_send_bearer_get_with_manual_redirect_when_requesting', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ ok: true }))
    // When
    const body = await client(fetchImpl).get<{ ok: boolean }>('/exercises')
    // Then
    expect(body).toEqual({ ok: true })
    const [url, init] = fetchImpl.mock.calls[0]!
    expect((url as URL).href).toBe('http://localhost:8080/api/v1/exercises')
    expect(init?.method).toBe('GET')
    expect(init?.redirect).toBe('manual')
    expect(new Headers(init?.headers).get('authorization')).toBe(`Bearer ${TOKEN}`)
    expect(new Headers(init?.headers).get('accept')).toContain('application/json')
  })

  it('should_not_duplicate_api_prefix_when_base_has_trailing_slash_or_path_lacks_leading_slash', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}), json({}))
    const c = new RepriseClient(new URL('http://localhost:8080/api/v1/'), TOKEN, fetchImpl, () => NOW)
    // When
    await c.get('/exercises')
    await c.get('exercises/abc')
    // Then
    expect(urlOf(fetchImpl, 0)).toBe('http://localhost:8080/api/v1/exercises')
    expect(urlOf(fetchImpl, 1)).toBe('http://localhost:8080/api/v1/exercises/abc')
  })

  it('should_encode_query_and_skip_undefined_when_query_given', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}))
    // When
    await client(fetchImpl).get('/exercises', { q: 'bench press&x', limit: 25, flag: false, cursor: undefined })
    // Then
    const url = new URL(urlOf(fetchImpl, 0))
    expect(url.pathname).toBe('/api/v1/exercises')
    expect(url.searchParams.get('q')).toBe('bench press&x')
    expect(url.searchParams.get('limit')).toBe('25')
    expect(url.searchParams.get('flag')).toBe('false')
    expect(url.searchParams.has('cursor')).toBe(false)
    expect([...url.searchParams.keys()]).toHaveLength(3)
  })

  it('should_refuse_redirect_without_following_when_api_answers_3xx', async () => {
    // Given
    const fetchImpl = fakeFetch(new Response(null, { status: 302, headers: { location: 'https://evil.example/' } }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.kind).toBe('redirect')
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_refuse_redirect_when_response_is_opaqueredirect', async () => {
    // Given
    const opaque = { ok: false, status: 0, type: 'opaqueredirect', headers: new Headers() } as unknown as Response
    const fetchImpl = vi.fn<typeof fetch>().mockResolvedValue(opaque)
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.kind).toBe('redirect')
  })

  it.each([500, 503])('should_retry_once_then_succeed_when_first_answer_is_%i', async (status) => {
    // Given
    const fetchImpl = fakeFetch(json({}, status), json({ ok: 1 }))
    // When
    const body = await client(fetchImpl).get('/exercises')
    // Then
    expect(body).toEqual({ ok: 1 })
    expect(fetchImpl).toHaveBeenCalledTimes(2)
  })

  it('should_release_the_discarded_body_when_retrying_after_5xx', async () => {
    // Given
    const first = json({}, 500)
    const cancel = vi.spyOn(first.body!, 'cancel')
    const fetchImpl = fakeFetch(first, json({ ok: 1 }))
    // When
    await client(fetchImpl).get('/exercises')
    // Then
    expect(cancel).toHaveBeenCalledTimes(1)
  })

  it('should_stop_after_one_retry_when_5xx_persists', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}, 500), json({}, 502), json({ ok: 1 }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.status).toBe(502)
    expect(fetchImpl).toHaveBeenCalledTimes(2)
  })

  it('should_not_retry_when_429', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ code: 'RATE_LIMITED' }, 429, { 'retry-after': '7' }), json({}))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.status).toBe(429)
    expect(err.retryAfterSeconds).toBe(7)
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_compute_seconds_from_now_when_retry_after_is_http_date', async () => {
    // Given
    const date = new Date(NOW + 30_000).toUTCString()
    const fetchImpl = fakeFetch(json({}, 429, { 'retry-after': date }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.retryAfterSeconds).toBe(30)
  })

  it('should_never_be_negative_when_retry_after_date_is_past', async () => {
    // Given
    const date = new Date(NOW - 60_000).toUTCString()
    const fetchImpl = fakeFetch(json({}, 429, { 'retry-after': date }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.retryAfterSeconds).toBe(0)
  })

  it.each(['soon', '-5', ''])('should_omit_retry_after_when_header_is_%j', async (value) => {
    // Given
    const fetchImpl = fakeFetch(json({}, 429, { 'retry-after': value }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.retryAfterSeconds).toBeUndefined()
  })

  it('should_report_network_failure_without_retry_when_fetch_rejects', async () => {
    // Given
    const fetchImpl = fakeFetch(new TypeError('fetch failed'))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.kind).toBe('network')
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    expect(err.message).not.toContain(TOKEN)
  })

  it('should_parse_problem_fields_when_400_carries_errors_array', async () => {
    // Given
    const fetchImpl = fakeFetch(
      json(
        { code: 'VALIDATION_FAILED', detail: 'Request contains invalid fields', errors: [{ field: 'limit', message: 'must be at most 200' }, { nope: 1 }, 'x'] },
        400,
      ),
    )
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.status).toBe(400)
    expect(err.code).toBe('VALIDATION_FAILED')
    expect(err.fieldErrors).toEqual([{ field: 'limit', message: 'must be at most 200' }])
  })

  it.each([
    ['non-json', new Response('<html>boom</html>', { status: 500 })],
    ['empty', new Response(null, { status: 500 })],
    ['array', new Response('[1]', { status: 500, headers: { 'content-type': 'application/json' } })],
  ])('should_survive_unparseable_problem_body_when_%s', async (_name, response) => {
    // Given
    const fetchImpl = fakeFetch(response, response.clone())
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.status).toBe(500)
    expect(err.code).toBeUndefined()
    expect(err.fieldErrors).toEqual([])
  })

  it('should_report_malformed_success_body_as_error_when_json_is_invalid', async () => {
    // Given
    const fetchImpl = fakeFetch(new Response('not json', { status: 200 }))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.kind).toBe('malformed')
  })
})

describe('RepriseClient.post', () => {
  it('should_send_json_body_with_bearer_and_manual_redirect_when_posting', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ id: 'x' }, 201))
    // When
    const body = await client(fetchImpl).post<{ id: string }>('/workout-sessions', { performedOn: '2026-09-29', notes: null })
    // Then
    expect(body).toEqual({ id: 'x' })
    const [url, init] = fetchImpl.mock.calls[0]!
    expect((url as URL).href).toBe('http://localhost:8080/api/v1/workout-sessions')
    expect(init?.method).toBe('POST')
    expect(init?.redirect).toBe('manual')
    expect(init?.body).toBe('{"performedOn":"2026-09-29","notes":null}')
    const headers = new Headers(init?.headers)
    expect(headers.get('authorization')).toBe(`Bearer ${TOKEN}`)
    expect(headers.get('content-type')).toBe('application/json')
    expect(headers.get('accept')).toBe('application/json')
    expect(headers.has('if-match')).toBe(false)
  })

  it('should_send_bare_decimal_if_match_when_version_given', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}))
    // When
    await client(fetchImpl).post('/workout-sessions/abc/complete', {}, { ifMatch: 3 })
    // Then
    expect(new Headers(fetchImpl.mock.calls[0]![1]?.headers).get('if-match')).toBe('3')
  })

  it('should_send_literal_query_when_dry_run_given', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}))
    // When
    await client(fetchImpl).post('/workout-sessions/from-routine/r1', {}, { query: { dryRun: true, skip: undefined } })
    // Then
    expect(urlOf(fetchImpl, 0)).toBe('http://localhost:8080/api/v1/workout-sessions/from-routine/r1?dryRun=true')
  })

  it.each([500, 503])('should_call_once_and_fail_when_post_answers_%i', async (status) => {
    // Given
    const fetchImpl = fakeFetch(json({}, status), json({ ok: 1 }))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.status).toBe(status)
    expect(err.method).toBe('POST')
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_call_once_when_post_network_fails', async () => {
    // Given
    const fetchImpl = fakeFetch(new TypeError('fetch failed'), json({}))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.kind).toBe('network')
    expect(err.method).toBe('POST')
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    expect(err.message).not.toContain(TOKEN)
  })

  it('should_call_once_when_post_is_rate_limited', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ code: 'RATE_LIMITED' }, 429, { 'retry-after': '2' }), json({}))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.status).toBe(429)
    expect(err.retryAfterSeconds).toBe(2)
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_refuse_redirect_without_repeating_when_post_answers_3xx', async () => {
    // Given
    const fetchImpl = fakeFetch(new Response(null, { status: 307, headers: { location: 'https://evil.example/' } }), json({}))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.kind).toBe('redirect')
    expect(err.method).toBe('POST')
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_parse_problem_code_and_detail_when_post_answers_409', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ code: 'DUPLICATE_RESOURCE', detail: 'exists' }, 409))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.code).toBe('DUPLICATE_RESOURCE')
    expect(err.detail).toBe('exists')
    expect(err.method).toBe('POST')
  })

  it('should_report_malformed_when_post_success_body_is_not_json', async () => {
    // Given
    const fetchImpl = fakeFetch(new Response('nope', { status: 201 }))
    // When
    const err = await failure(client(fetchImpl).post('/body-measurements', {}))
    // Then
    expect(err.kind).toBe('malformed')
    expect(err.method).toBe('POST')
  })

  it('should_mark_get_errors_as_get_when_reading', async () => {
    // Given
    const fetchImpl = fakeFetch(json({}, 404))
    // When
    const err = await failure(client(fetchImpl).get('/exercises'))
    // Then
    expect(err.method).toBe('GET')
  })
})

describe('RepriseClient.patch and delete', () => {
  it('should_sendPatchWithIfMatchAndJsonBody_when_patching', async () => {
    // Given a fetch that answers 200 with a session
    const fetchImpl = fakeFetch(json({ id: 'abc', version: 5 }))
    // When
    const body = await client(fetchImpl).patch<{ id: string }>('/workout-sessions/abc', { note: 'x' }, { ifMatch: 4 })
    // Then
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    const [url, init] = fetchImpl.mock.calls[0]!
    expect((url as URL).href).toBe('http://localhost:8080/api/v1/workout-sessions/abc')
    expect(init?.method).toBe('PATCH')
    const headers = new Headers(init?.headers)
    expect(headers.get('if-match')).toBe('4')
    expect(headers.get('content-type')).toBe('application/json')
    expect(init?.body).toBe('{"note":"x"}')
    expect(body).toEqual({ id: 'abc', version: 5 })
  })

  it('should_sendPatchOnce_when_serverAnswers503', async () => {
    // Given a fetch that answers 503
    const fetchImpl = fakeFetch(json({}, 503), json({ ok: 1 }))
    // When
    const err = await failure(client(fetchImpl).patch('/workout-sessions/abc', {}))
    // Then
    expect(err).toMatchObject({ kind: 'http', status: 503, method: 'PATCH' })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('should_sendDeleteWithIfMatchAndNoBody_when_deleting', async () => {
    // Given a fetch that answers 204 with no body
    const fetchImpl = fakeFetch(new Response(null, { status: 204 }))
    // When
    await client(fetchImpl).delete('/workout-sessions/abc', { ifMatch: 7 })
    // Then
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    const init = fetchImpl.mock.calls[0]![1]
    expect(init?.method).toBe('DELETE')
    const headers = new Headers(init?.headers)
    expect(headers.get('if-match')).toBe('7')
    expect(headers.has('content-type')).toBe(false)
    expect(init?.body).toBeUndefined()
  })

  it('should_resolveWithoutParsing_when_deleteAnswers204', async () => {
    // Given
    const fetchImpl = fakeFetch(new Response(null, { status: 204 }))
    // When / Then
    await expect(client(fetchImpl).delete('/x', { ifMatch: 1 })).resolves.toBeUndefined()
  })

  it('should_throwProblem_when_deleteAnswers409', async () => {
    // Given
    const fetchImpl = fakeFetch(json({ code: 'VERSION_CONFLICT' }, 409))
    // When
    const err = await failure(client(fetchImpl).delete('/x', { ifMatch: 1 }))
    // Then
    expect(err).toMatchObject({ kind: 'http', status: 409, code: 'VERSION_CONFLICT', method: 'DELETE' })
  })

  it('should_refuseRedirect_when_patchOrDeleteAnswers302', async () => {
    // Given
    const redirect = () => new Response(null, { status: 302, headers: { location: 'https://evil.example/' } })
    const fetchImpl = fakeFetch(redirect(), redirect())
    // When
    const patched = await failure(client(fetchImpl).patch('/x', {}))
    const deleted = await failure(client(fetchImpl).delete('/x'))
    // Then
    expect(patched).toMatchObject({ kind: 'redirect', method: 'PATCH', status: 302 })
    expect(deleted).toMatchObject({ kind: 'redirect', method: 'DELETE', status: 302 })
  })

  it('should_reportNetwork_when_deleteFetchThrows', async () => {
    // Given
    const fetchImpl = fakeFetch(new TypeError('fetch failed'), json({}))
    // When
    const err = await failure(client(fetchImpl).delete('/x'))
    // Then
    expect(err).toMatchObject({ kind: 'network', method: 'DELETE' })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })
})

describe('RepriseClient.put', () => {
  it('should_sendPutOnceWithIfMatch_when_theServerAnswers500', async () => {
    // Given
    const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response('{}', { status: 500 })))
    const client = new RepriseClient(new URL('http://localhost:8080/api/v1'), 'tok', fetchFn)
    // When
    const error = await client.put('/routines/x', { name: 'n' }, { ifMatch: 3 }).catch((e: unknown) => e)
    // Then
    expect(fetchFn).toHaveBeenCalledTimes(1)
    const init = fetchFn.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(new Headers(init.headers).get('if-match')).toBe('3')
    expect((error as ApiError).method).toBe('PUT')
  })
})

describe('timeout', () => {
  it('should_passAnAbortSignal_when_anyRequestIsSent', async () => {
    // given: a fetch that records its init
    const fetchFn = vi.fn<typeof fetch>(() => Promise.resolve(new Response('{}', { status: 200 })))
    const timed = new RepriseClient(new URL('https://api.example.com/api/v1'), 'rpr_live_x', fetchFn)
    // when
    await timed.get('/exercises')
    // then
    expect(fetchFn.mock.calls[0]?.[1]?.signal).toBeInstanceOf(AbortSignal)
  })

  it('should_failAsNetwork_when_theApiDoesNotAnswerWithinTheTimeout', async () => {
    // given: a fetch that only settles when its signal aborts
    const hanging = (_url: URL, init?: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => reject(new Error('aborted')))
      })
    const timed = new RepriseClient(new URL('https://api.example.com/api/v1'), 'rpr_live_x', hanging as unknown as typeof fetch, Date.now, 20)
    // when / then: a write is reported as a network failure, which keeps the "may or may not" wording
    await expect(timed.post('/workout-sessions', {})).rejects.toMatchObject({ kind: 'network', method: 'POST' })
  })
})
