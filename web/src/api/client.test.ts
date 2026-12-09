import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { setupServer } from 'msw/node'
import { http, HttpResponse } from 'msw'
import { createApiClient, SessionExpiredError, type StoredTokens, type TokenStore } from './client'
import { ProblemError } from './problem'

const BASE = 'http://api.test/api/v1'

function inMemoryTokens(initial: StoredTokens | null): TokenStore & { current: StoredTokens | null } {
  return {
    current: initial,
    read() {
      return Promise.resolve(this.current)
    },
    write(tokens: StoredTokens) {
      this.current = tokens
      return Promise.resolve()
    },
    clear() {
      this.current = null
      return Promise.resolve()
    },
  }
}

/**
 * Reads a downloaded blob's bytes in either of the two `Blob` implementations this suite meets.
 *
 * Under Node 22 `Response.blob()` hands back Node's own `Blob`, which implements `text()`. Under
 * Node 24 — what CI runs, and what this project targets — it hands back the jsdom global instead,
 * whose prototype is only `size`, `slice` and `type`: calling `text()` on it throws. jsdom's
 * `FileReader` reads that one and refuses Node's, so neither route covers both and the branch has
 * to stay. Production never reads a blob this way; it passes it to `URL.createObjectURL`.
 */
function bytesOf(blob: Blob): Promise<string> {
  if (typeof blob.text === 'function') {
    return blob.text()
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => {
      const { result } = reader
      if (typeof result === 'string') {
        resolve(result)
      } else {
        reject(new Error('the blob did not read back as text'))
      }
    }
    reader.onerror = () => reject(reader.error ?? new Error('the blob could not be read'))
    reader.readAsText(blob)
  })
}

let refreshCalls = 0
const server = setupServer()

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => {
  server.resetHandlers()
  refreshCalls = 0
})
afterAll(() => server.close())

describe('createApiClient', () => {
  it('should_downloadTheBlobAndParseTheAttachmentFilename_when_theResponseIsSuccessful', async () => {
    // given
    server.use(
      http.get(`${BASE}/export/sessions`, () =>
        new HttpResponse('session_id,performed_on\n1,2026-09-21', {
          headers: {
            'Content-Type': 'text/csv;charset=UTF-8',
            'Content-Disposition': 'attachment; filename="reprise-sessions-2026-09-21.csv"',
          },
        }),
      ),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when
    const result = await client.download('/export/sessions?format=CSV&profile=SUMMARY')

    // then
    expect(result.filename).toBe('reprise-sessions-2026-09-21.csv')
    expect(result.blob.type).toBe('text/csv;charset=utf-8')
    expect(await bytesOf(result.blob)).toContain('session_id,performed_on')
  })

  it('should_refreshOnceAndRetry_when_aDownloadMeets401', async () => {
    // given
    server.use(
      http.post(`${BASE}/auth/refresh`, () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'fresh', refreshToken: 'r2', expiresIn: 900 })
      }),
      http.get(`${BASE}/export/sessions`, ({ request }) => {
        if (request.headers.get('authorization') !== 'Bearer fresh') {
          return HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 })
        }
        return new HttpResponse('session_id\n')
      }),
    )
    const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when
    const result = await client.download('/export/sessions?format=CSV&profile=SUMMARY')

    // then
    expect(refreshCalls).toBe(1)
    expect(await bytesOf(result.blob)).toBe('session_id\n')
    expect(tokens.current).toEqual({ accessToken: 'fresh', refreshToken: 'r2' })
  })

  it('should_returnNoFilename_when_contentDispositionHasNoParseableFilename', async () => {
    // given
    server.use(
      http.get(
        `${BASE}/export/sessions`,
        () => new HttpResponse('session_id\n', { headers: { 'Content-Disposition': 'attachment' } }),
      ),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when
    const result = await client.download('/export/sessions?format=CSV')

    // then
    expect(result.filename).toBeNull()
  })

  it('should_throwAParsedProblem_when_aDownloadIsRefused', async () => {
    // given
    server.use(
      http.get(`${BASE}/export/sessions`, () =>
        HttpResponse.json(
          { title: 'Bad Request', status: 400, detail: 'profile is not allowed for PDF' },
          { status: 400 },
        ),
      ),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when / then
    await expect(client.download('/export/sessions?format=PDF&profile=FULL')).rejects.toMatchObject({
      problem: { status: 400, detail: 'profile is not allowed for PDF' },
    })
  })

  it('should_sendTheAccessTokenAsABearer_when_aTokenIsStored', async () => {
    // given
    let seen: string | null = null
    server.use(
      http.get(`${BASE}/routines`, ({ request }) => {
        seen = request.headers.get('authorization')
        return HttpResponse.json({ items: [] })
      }),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a1', refreshToken: 'r1' }),
    })

    // when
    await client.request('/routines')

    // then
    expect(seen).toBe('Bearer a1')
  })

  it('should_sendNoAuthorizationHeader_when_publicRequestWithStoredTokens', async () => {
    // given
    let seen: string | null = null
    server.use(
      http.post(`${BASE}/auth/login`, ({ request }) => {
        seen = request.headers.get('authorization')
        return HttpResponse.json({ ok: true })
      }),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a1', refreshToken: 'r1' }),
    })

    // when
    await client.publicRequest('/auth/login', { method: 'POST' })

    // then
    expect(seen).toBeNull()
  })

  it('should_throwProblemErrorWithoutRefreshing_when_publicRequestAnswers401', async () => {
    // given
    server.use(
      http.post(`${BASE}/auth/login`, () =>
        HttpResponse.json(
          { title: 'Unauthenticated', status: 401, detail: 'Email or password is incorrect' },
          { status: 401 },
        ),
      ),
      http.post(`${BASE}/auth/refresh`, () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'fresh', refreshToken: 'r2' })
      }),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a1', refreshToken: 'r1' }),
    })

    // when / then
    await expect(client.publicRequest('/auth/login', { method: 'POST' })).rejects.toMatchObject({
      problem: { detail: 'Email or password is incorrect' },
    })
    expect(refreshCalls).toBe(0)
  })

  it('should_returnUndefined_when_publicRequestAnswers204', async () => {
    // given
    server.use(http.post(`${BASE}/auth/password/forgot`, () => new HttpResponse(null, { status: 204 })))
    const client = createApiClient({ baseUrl: BASE, tokens: inMemoryTokens(null) })

    // when
    const result = await client.publicRequest('/auth/password/forgot', { method: 'POST' })

    // then
    expect(result).toBeUndefined()
  })

  it('should_refreshExactlyOnce_when_severalRequestsMeet401Together', async () => {
    // given: the screen-wake case. Three requests in flight, all rejected, all needing a
    // refresh. Two refreshes would rotate each other out and end the session.
    // The server accepts exactly one token: the one a refresh mints. The client starts holding an
    // expired one, which is what drives all three requests into a 401 at the same moment. Keeping
    // these two values distinct is the whole point of the fixture — an earlier version had the
    // client start with the token the server already accepted, so nothing ever 401'd and this test
    // silently exercised none of the refresh path.
    const ACCEPTED = 'fresh'
    server.use(
      http.post(`${BASE}/auth/refresh`, () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: ACCEPTED, refreshToken: 'r2', expiresIn: 900 })
      }),
      http.get(`${BASE}/routines`, ({ request }) => {
        if (request.headers.get('authorization') !== `Bearer ${ACCEPTED}`) {
          return HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 })
        }
        return HttpResponse.json({ items: [] })
      }),
    )
    const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when
    const results = await Promise.all([
      client.request('/routines'),
      client.request('/routines'),
      client.request('/routines'),
    ])

    // then
    expect(refreshCalls).toBe(1)
    expect(results).toEqual([{ items: [] }, { items: [] }, { items: [] }])
    expect(tokens.current).toEqual({ accessToken: 'fresh', refreshToken: 'r2' })
  })

  it('should_giveUpTheRefreshAndKeepTheSession_when_theServerNeverAnswers', async () => {
    // given: a refresh that the deadline cuts off. Without a deadline it would hold the cross-tab
    // lock for as long as the connection hangs, and every other tab's refresh would wait behind it.
    const deadline = vi
      .spyOn(AbortSignal, 'timeout')
      .mockReturnValue(AbortSignal.abort(new DOMException('timed out', 'TimeoutError')))
    server.use(
      http.get(`${BASE}/routines`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
    )
    const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when / then: the request fails, and the session is not thrown away over a slow network
    await expect(client.request('/routines')).rejects.toThrow()
    expect(deadline).toHaveBeenCalledWith(15_000)
    expect(tokens.current).toEqual({ accessToken: 'expired', refreshToken: 'r1' })
    deadline.mockRestore()
  })

  describe('with two tabs over one token store', () => {
    /** Web Locks as the browser grants them: one holder at a time, in the order asked. */
    function installLocks() {
      let tail: Promise<unknown> = Promise.resolve()
      const locks = {
        request<T>(_name: string, work: () => Promise<T>): Promise<T> {
          const run = tail.then(work, work)
          tail = run.catch(() => undefined)
          return run
        },
      }
      Object.defineProperty(navigator, 'locks', { value: locks, configurable: true })
    }

    afterEach(() => {
      Reflect.deleteProperty(navigator, 'locks')
    })

    /** The server as it really is: a refresh token is spent by its first use. */
    function rotatingServer() {
      let valid = 'r1'
      server.use(
        http.post(`${BASE}/auth/refresh`, async ({ request }) => {
          refreshCalls += 1
          const { refreshToken } = (await request.json()) as { refreshToken: string }
          if (refreshToken !== valid) {
            return HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 })
          }
          valid = `r${refreshCalls + 1}`
          return HttpResponse.json({ accessToken: 'fresh', refreshToken: valid, expiresIn: 900 })
        }),
        http.get(`${BASE}/routines`, ({ request }) => {
          if (request.headers.get('authorization') !== 'Bearer fresh') {
            return HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 })
          }
          return HttpResponse.json({ items: [] })
        }),
      )
    }

    it('should_refreshOnceAcrossTabs_when_bothMeet401Together', async () => {
      // given: two clients, as two tabs, sharing the one store IndexedDB gives them. Each has its
      // own single-flight slot, so nothing inside a tab can stop the other spending the same
      // refresh token, which the server reads as theft and answers by ending every session.
      installLocks()
      rotatingServer()
      const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
      const one = createApiClient({ baseUrl: BASE, tokens })
      const other = createApiClient({ baseUrl: BASE, tokens })

      // when
      const results = await Promise.all([one.request('/routines'), other.request('/routines')])

      // then: the second tab used what the first one fetched
      expect(refreshCalls).toBe(1)
      expect(results).toEqual([{ items: [] }, { items: [] }])
      expect(tokens.current).toEqual({ accessToken: 'fresh', refreshToken: 'r2' })
    })

    it('should_stillRefresh_when_theStoredTokenIsTheOneThatWasRefused', async () => {
      // given: the lock is there and nobody else has refreshed
      installLocks()
      rotatingServer()
      const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
      const client = createApiClient({ baseUrl: BASE, tokens })

      // when
      const result = await client.request('/routines')

      // then
      expect(refreshCalls).toBe(1)
      expect(result).toEqual({ items: [] })
    })
  })

  it('should_endTheSession_when_theRefreshItselfIsRejected', async () => {
    // given: the server saying the refresh token is spent or revoked — a different fact from
    // "the network is absent", and the only thing that legitimately logs a user out
    server.use(
      http.post(`${BASE}/auth/refresh`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
      http.get(`${BASE}/routines`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
    )
    const tokens = inMemoryTokens({ accessToken: 'stale', refreshToken: 'spent' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when / then
    await expect(client.request('/routines')).rejects.toBeInstanceOf(SessionExpiredError)
    expect(tokens.current).toBeNull()
  })

  it.each([500, 502, 503])(
    'should_keepTheSession_when_theRefreshFailsWithAServerFault %i',
    async (status) => {
      // given: the access token is stale and the refresh meets a server fault, not a refusal. A
      // restarting api behind the proxy answers 502 with no JSON body at all.
      server.use(
        http.post(`${BASE}/auth/refresh`, () => new HttpResponse(null, { status })),
        http.get(`${BASE}/routines`, () =>
          HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
        ),
      )
      const stored = { accessToken: 'stale', refreshToken: 'still-good' }
      const tokens = inMemoryTokens(stored)
      const client = createApiClient({ baseUrl: BASE, tokens })

      // when
      const failure = await client.request('/routines').catch((cause: unknown) => cause)

      // then: a fault to retry later, and the refresh token the server never judged is kept
      expect(failure).toBeInstanceOf(ProblemError)
      expect((failure as ProblemError).problem.status).toBe(status)
      expect(tokens.current).toEqual(stored)
    },
  )

  it('should_endTheSession_when_theRefreshIsRefusedAsMalformed', async () => {
    // given: a 400 is the server judging the token it was sent, so it is a refusal like the 401
    server.use(
      http.post(`${BASE}/auth/refresh`, () =>
        HttpResponse.json({ title: 'Bad Request', status: 400 }, { status: 400 }),
      ),
      http.get(`${BASE}/routines`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
    )
    const tokens = inMemoryTokens({ accessToken: 'stale', refreshToken: 'garbled' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when / then
    await expect(client.request('/routines')).rejects.toBeInstanceOf(SessionExpiredError)
    expect(tokens.current).toBeNull()
  })

  it('should_throwAParsedProblem_when_theServerRefusesForAnyOtherReason', async () => {
    // given
    server.use(
      http.put(`${BASE}/routines/1`, () =>
        HttpResponse.json(
          { title: 'Conflict', status: 409, detail: 'stale version', code: 'VERSION_CONFLICT' },
          { status: 409 },
        ),
      ),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when / then
    await expect(client.request('/routines/1', { method: 'PUT' })).rejects.toBeInstanceOf(ProblemError)
    await expect(client.request('/routines/1', { method: 'PUT' })).rejects.toMatchObject({
      problem: { status: 409, code: 'VERSION_CONFLICT' },
    })
  })

  it('should_returnUndefined_when_theResponseIs204', async () => {
    // given: DELETE answers 204, and calling .json() on an empty body throws
    server.use(http.delete(`${BASE}/routines/1`, () => new HttpResponse(null, { status: 204 })))
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when
    const result = await client.request('/routines/1', { method: 'DELETE' })

    // then
    expect(result).toBeUndefined()
  })

  it('should_notAttemptARefresh_when_thereIsNoStoredSession', async () => {
    // given: a logged-out client must fail fast rather than POST a null refresh token
    server.use(
      http.get(`${BASE}/routines`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
    )
    const client = createApiClient({ baseUrl: BASE, tokens: inMemoryTokens(null) })

    // when / then
    await expect(client.request('/routines')).rejects.toBeInstanceOf(SessionExpiredError)
    expect(refreshCalls).toBe(0)
  })

  it('should_throwAUsableProblemError_when_theBodyIsNotJson', async () => {
    // given: a gateway answering HTML instead of the API's problem document. This is the exact
    // case `problem.ts` was written for, and `readBody`'s catch is the only thing standing
    // between it and a SyntaxError thrown from inside the fetch wrapper.
    server.use(
      http.get(`${BASE}/routines`, () =>
        HttpResponse.text('<html>502 Bad Gateway</html>', { status: 502 }),
      ),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when
    const error = await client.request('/routines').catch((thrown: unknown) => thrown)

    // then
    expect(error).toBeInstanceOf(ProblemError)
    expect((error as ProblemError).problem.status).toBe(502)
    expect((error as ProblemError).problem.detail).toContain('502')
  })

  it('should_clearTheSessionAndNotLoop_when_theRetryAlso401s', async () => {
    // given: a refresh that succeeds but mints a token the server still rejects. Something is
    // wrong server-side; the client's job is to stop cleanly rather than hammer the endpoint.
    server.use(
      http.post(`${BASE}/auth/refresh`, () => {
        refreshCalls += 1
        return HttpResponse.json({ accessToken: 'still-bad', refreshToken: 'r2', expiresIn: 900 })
      }),
      http.get(`${BASE}/routines`, () =>
        HttpResponse.json({ title: 'Unauthenticated', status: 401 }, { status: 401 }),
      ),
    )
    const tokens = inMemoryTokens({ accessToken: 'expired', refreshToken: 'r1' })
    const client = createApiClient({ baseUrl: BASE, tokens })

    // when
    const error = await client.request('/routines').catch((thrown: unknown) => thrown)

    // then: exactly one refresh and one retry, then a clean stop with the session cleared
    expect(error).toBeInstanceOf(SessionExpiredError)
    expect(refreshCalls).toBe(1)
    expect(tokens.current).toBeNull()
  })

  it('should_setJsonContentType_when_theRequestCarriesABody', async () => {
    // given
    let seen: string | null = null
    server.use(
      http.post(`${BASE}/routines`, ({ request }) => {
        seen = request.headers.get('content-type')
        return HttpResponse.json({ id: 'r-1' })
      }),
    )
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })

    // when
    await client.request('/routines', { method: 'POST', body: JSON.stringify({ name: 'Push' }) })

    // then
    expect(seen).toBe('application/json')
  })

  it('should_leaveMultipartContentTypeToTheBrowser_and_keepJsonDefaultForOtherBodies', async () => {
    // given: FormData needs the browser-generated boundary, while ordinary JSON callers still
    // depend on the client's default header.
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response(null, { status: 204 }))
    const client = createApiClient({
      baseUrl: BASE,
      tokens: inMemoryTokens({ accessToken: 'a', refreshToken: 'r' }),
    })
    const multipart = new FormData()
    multipart.append('file', new File(['session_id\n1'], 'history.csv', { type: 'text/csv' }))

    // when
    await client.request('/import/sessions', { method: 'POST', body: multipart })
    await client.request('/routines', { method: 'POST', body: JSON.stringify({ name: 'Push' }) })

    // then: fetch itself receives no manual multipart header, leaving it free to add the boundary.
    const multipartHeaders = new Headers((fetch.mock.calls[0]?.[1] as RequestInit).headers)
    const jsonHeaders = new Headers((fetch.mock.calls[1]?.[1] as RequestInit).headers)
    expect(multipartHeaders.has('Content-Type')).toBe(false)
    expect(jsonHeaders.get('Content-Type')).toBe('application/json')
    fetch.mockRestore()
  })
})
