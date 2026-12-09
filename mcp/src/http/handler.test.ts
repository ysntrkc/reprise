import { afterEach, describe, expect, it, vi } from 'vitest'
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client'
import { McpServer } from '@modelcontextprotocol/server'
import { createHandler, LIMITS, type HandlerDeps } from './handler.js'

const PUBLIC = new URL('https://app.reprise.fyi/mcp')
const CONFIG = {
  baseUrl: new URL('http://api:8080/api/v1'),
  publicUrl: PUBLIC,
  authorizationServer: new URL('https://reprise.example'),
  port: 8090,
}
const METADATA = 'https://reprise.example/.well-known/oauth-protected-resource/mcp'
const TOKEN_A = 'rpr_live_AAAAAAAAsecretA'
const TOKEN_B = 'rpr_live_BBBBBBBBsecretB'

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } })
}

function current(scopes: string[], expiresAt: string | null = null) {
  return json({ id: 'id', name: 'n', tokenPrefix: 'AAAAAAAA', scopes, expiresAt })
}

/** API stub: `/api-tokens/current` answers per token; everything else an empty page. Records every call. */
function api(scopesByToken: Record<string, string[] | 401>) {
  const calls: { url: string; auth: string | null }[] = []
  const fetchImpl = vi.fn((input: string | URL | Request, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input)
    const auth = new Headers(init?.headers).get('authorization')
    calls.push({ url, auth })
    const token = auth?.replace(/^Bearer /, '') ?? ''
    if (url.endsWith('/api-tokens/current')) {
      const scopes = scopesByToken[token]
      return Promise.resolve(scopes === undefined || scopes === 401 ? json({ code: 'UNAUTHENTICATED' }, 401) : current(scopes))
    }
    return Promise.resolve(json({ items: [], hasMore: false, nextCursor: null }))
  })
  return { fetchImpl: fetchImpl as unknown as typeof fetch, calls }
}

function deps(over: Partial<HandlerDeps> & Pick<HandlerDeps, 'fetchImpl'>): HandlerDeps & { lines: string[] } {
  const lines: string[] = []
  return { config: CONFIG, now: Date.now, log: (l) => lines.push(l), lines, ...over }
}

async function connect(handler: (r: Request) => Promise<Response>, token: string): Promise<Client> {
  const client = new Client({ name: 't', version: '0' })
  const fetchViaHandler = (async (input: string | URL | Request, init?: RequestInit) => {
    const headers = new Headers(init?.headers)
    headers.set('authorization', `Bearer ${token}`)
    return handler(new Request(input, { ...init, headers }))
  }) as typeof fetch
  await client.connect(new StreamableHTTPClientTransport(PUBLIC, { fetch: fetchViaHandler }))
  return client
}

function rpc(token: string | undefined, init: { method?: string; headers?: Record<string, string>; body?: string } = {}): Request {
  return new Request(PUBLIC, {
    method: init.method ?? 'POST',
    headers: {
      'content-type': 'application/json',
      accept: 'application/json, text/event-stream',
      ...(token !== undefined ? { authorization: `Bearer ${token}` } : {}),
      ...init.headers,
    },
    ...((init.method ?? 'POST') === 'POST' ? { body: init.body ?? JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/list' }) } : {}),
  })
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('createHandler', () => {
  it('should_listOnlyTheCallersScopedTools_when_aClientConnects', async () => {
    // given: token A may read exercises only
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl }))
    // when
    const client = await connect(handler, TOKEN_A)
    const names = (await client.listTools()).tools.map((t) => t.name)
    // then
    expect(names).toContain('search_exercises')
    expect(names).not.toContain('list_workout_sessions')
  })

  it('should_omitWriteTools_when_writeToolsEnabledIsFalse', async () => {
    // given: caller has sessions:read and sessions:write, but writeToolsEnabled is false
    const fetchImpl = vi.fn((input: string | URL | Request) => {
      const url = String(input instanceof Request ? input.url : input)
      if (url.endsWith('/api-tokens/current')) {
        return Promise.resolve(
          json({
            id: 'id',
            name: 'n',
            tokenPrefix: 'AAAAAAAA',
            scopes: ['sessions:read', 'sessions:write'],
            expiresAt: null,
            writeToolsEnabled: false,
          }),
        )
      }
      return Promise.resolve(json({ items: [], hasMore: false, nextCursor: null }))
    }) as unknown as typeof fetch
    const handler = createHandler(deps({ fetchImpl }))
    // when
    const client = await connect(handler, TOKEN_A)
    const names = (await client.listTools()).tools.map((t) => t.name)
    // then
    expect(names).toContain('list_workout_sessions')
    expect(names).not.toContain('create_workout_session')
    expect(names).not.toContain('create_session_from_routine')
    expect(names).not.toContain('complete_workout_session')
    expect(names).not.toContain('update_workout_session')
    expect(names).not.toContain('delete_workout_session')
    expect(names).not.toContain('edit_session_sets')
  })

  it('should_neverCrossTokens_when_twoCallersInterleave', async () => {
    // given: both tokens may read exercises; every upstream call is recorded with its Authorization
    const stub = api({ [TOKEN_A]: ['exercises:read'], [TOKEN_B]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl: stub.fetchImpl }))
    const [a, b] = await Promise.all([connect(handler, TOKEN_A), connect(handler, TOKEN_B)])
    // when: calls interleave
    await Promise.all([
      a.callTool({ name: 'search_exercises', arguments: {} }),
      b.callTool({ name: 'search_exercises', arguments: {} }),
      a.callTool({ name: 'search_exercises', arguments: {} }),
      b.callTool({ name: 'search_exercises', arguments: {} }),
    ])
    // then: four exercise searches, two per token, never mixed
    const searches = stub.calls.filter((c) => c.url.includes('/exercises'))
    expect(searches.filter((c) => c.auth === `Bearer ${TOKEN_A}`)).toHaveLength(2)
    expect(searches.filter((c) => c.auth === `Bearer ${TOKEN_B}`)).toHaveLength(2)
  })

  it('should_closeTheServer_when_eachRequestEnds', async () => {
    // given
    const close = vi.spyOn(McpServer.prototype, 'close')
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl }))
    // when
    await handler(rpc(TOKEN_A))
    await handler(rpc(TOKEN_A))
    // then
    expect(close).toHaveBeenCalledTimes(2)
  })

  it.each([
    ['no header', undefined],
    ['a non-Reprise token', 'sk_live_abc'],
  ])('should_challenge_when_%s', async (_label, token) => {
    const { fetchImpl, calls } = api({})
    const response = await createHandler(deps({ fetchImpl }))(rpc(token))
    expect(response.status).toBe(401)
    expect(response.headers.get('www-authenticate')).toBe(`Bearer resource_metadata="${METADATA}"`)
    expect(calls).toHaveLength(0)
  })

  it('should_challengeInvalidToken_when_discoveryAnswers401', async () => {
    // given: a revoked token
    const { fetchImpl } = api({ [TOKEN_A]: 401 })
    // when
    const response = await createHandler(deps({ fetchImpl }))(rpc(TOKEN_A))
    // then
    expect(response.status).toBe(401)
    expect(response.headers.get('www-authenticate')).toBe(`Bearer error="invalid_token", resource_metadata="${METADATA}"`)
  })

  it('should_discoverOncePerMinute_when_theSameTokenCallsAgain', async () => {
    // given
    let now = 1_000_000
    const stub = api({ [TOKEN_A]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl: stub.fetchImpl, now: () => now }))
    const discoveries = () => stub.calls.filter((c) => c.url.endsWith('/api-tokens/current')).length
    // when / then
    await handler(rpc(TOKEN_A))
    await handler(rpc(TOKEN_A))
    expect(discoveries()).toBe(1)
    now += 60_001
    await handler(rpc(TOKEN_A))
    expect(discoveries()).toBe(2)
  })

  it.each([
    ['wrong host', new Request('http://evil.example/mcp', { method: 'POST' }), 403],
    ['wrong origin', rpc(TOKEN_A, { headers: { origin: 'https://evil.example' } }), 403],
    ['GET', rpc(TOKEN_A, { method: 'GET' }), 405],
    ['DELETE', rpc(TOKEN_A, { method: 'DELETE' }), 405],
    ['text body', rpc(TOKEN_A, { headers: { 'content-type': 'text/plain' } }), 415],
    ['oversized body', rpc(TOKEN_A, { headers: { 'content-length': String(LIMITS.maxBodyBytes + 1) } }), 413],
    ['another path', new Request('https://app.reprise.fyi/other', { method: 'POST' }), 404],
  ])('should_refuse_when_%s', async (_label, request, status) => {
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const response = await createHandler(deps({ fetchImpl }))(request)
    expect(response.status).toBe(status)
    if (status === 405) expect(response.headers.get('allow')).toBe('POST')
  })

  it('should_answerHealthWithoutAuthentication_when_healthzIsRequested', async () => {
    const { fetchImpl, calls } = api({})
    const response = await createHandler(deps({ fetchImpl }))(new Request('http://localhost:8090/healthz'))
    expect(response.status).toBe(200)
    expect(calls).toHaveLength(0)
  })

  it('should_writeNoLogLine_when_healthzIsRequested_and_stillLogOtherRequests', async () => {
    // given
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const d = deps({ fetchImpl })
    const handler = createHandler(d)
    // when
    await handler(new Request('http://localhost:8090/healthz'))
    // then
    expect(d.lines).toHaveLength(0)
    // when
    await handler(rpc(TOKEN_A))
    // then
    expect(d.lines).toHaveLength(1)
  })

  it('should_acceptARequest_when_noOriginIsSent', async () => {
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const response = await createHandler(deps({ fetchImpl }))(rpc(TOKEN_A))
    expect(response.status).toBe(200)
  })

  it('should_limitTheToken_when_itExceedsSixtyRequestsAMinute', async () => {
    // given
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl, now: () => 5_000_000 }))
    // when
    for (let i = 0; i < LIMITS.perTokenPerMinute; i++) expect((await handler(rpc(TOKEN_A))).status).toBe(200)
    const limited = await handler(rpc(TOKEN_A))
    // then
    expect(limited.status).toBe(429)
    expect(Number(limited.headers.get('retry-after'))).toBeGreaterThan(0)
  })

  it('should_refuseTheNinthConcurrentRequest_when_eightAreInFlight', async () => {
    // given: discovery hangs until released
    let release: () => void = () => undefined
    const gate = new Promise<void>((resolve) => (release = resolve))
    const fetchImpl = (async () => {
      await gate
      return current(['exercises:read'])
    }) as unknown as typeof fetch
    const handler = createHandler(deps({ fetchImpl }))
    const tokens = Array.from({ length: 9 }, (_, i) => `rpr_live_CONC000${String(i)}`)
    // when
    const pending = tokens.slice(0, 8).map((t) => handler(rpc(t)))
    const ninth = await handler(rpc(tokens[8]))
    release()
    await Promise.all(pending)
    // then
    expect(ninth.status).toBe(503)
    expect(ninth.headers.get('retry-after')).toBe('1')
  })

  it('should_answer502_and_keepServing_when_theApiIsUnreachable', async () => {
    // given: Review Focus 3 and 4 — twenty failures in a row, then the API comes back
    let up = false
    const healthy = api({ [TOKEN_A]: ['exercises:read'] })
    const fetchImpl = (async (input: string | URL | Request, init?: RequestInit) => {
      if (!up) throw new TypeError('fetch failed')
      return healthy.fetchImpl(input, init)
    }) as typeof fetch
    const d = deps({ fetchImpl, now: (() => { let t = 0; return () => (t += 61_000) })() })
    const handler = createHandler(d)
    // when
    for (let i = 0; i < 20; i++) expect((await handler(rpc(TOKEN_A))).status).toBe(502)
    up = true
    const after = await handler(rpc(TOKEN_A))
    // then: no slot leaked, so no 503
    expect(after.status).toBe(200)
  })

  it('should_logOneLinePerRequest_withoutTheToken', async () => {
    // given
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const d = deps({ fetchImpl })
    // when
    await createHandler(d)(rpc(TOKEN_A))
    // then
    expect(d.lines).toHaveLength(1)
    expect(d.lines[0]).toMatch(/^POST \/mcp 200 \d+ms rpr_live_AAAAAAAA$/)
    expect(d.lines.join('\n')).not.toContain('secretA')
  })

  it('should_answer504_and_releaseEverything_when_aBatchNeverCompletes', async () => {
    // given: a batch whose call is cancelled by its own notification never gets a response
    const close = vi.spyOn(McpServer.prototype, 'close')
    const tokens = Array.from({ length: 8 }, (_, i) => `rpr_live_HANG000${String(i)}`)
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'], ...Object.fromEntries(tokens.map((t) => [t, ['exercises:read']])) })
    const handler = createHandler(deps({ fetchImpl, requestDeadlineMs: 50 }))
    const batch = JSON.stringify([
      { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'search_exercises', arguments: {} } },
      { jsonrpc: '2.0', method: 'notifications/cancelled', params: { requestId: 1 } },
    ])
    // when
    const responses = await Promise.all(tokens.map((t) => handler(rpc(t, { body: batch }))))
    const after = await handler(rpc(TOKEN_A))
    // then
    expect(responses.map((r) => r.status)).toEqual(Array<number>(8).fill(504))
    expect(await responses[0]?.text()).toBe('The request took too long; a write may or may not have been saved, so check before retrying.')
    expect(close).toHaveBeenCalledTimes(8 + 1)
    expect(after.status).toBe(200)
  })

  it('should_answer500_and_releaseTheSlot_when_theTransportThrows', async () => {
    // given
    const close = vi.spyOn(McpServer.prototype, 'close')
    vi.spyOn(McpServer.prototype, 'connect').mockRejectedValue(new Error('boom'))
    const { fetchImpl } = api({ [TOKEN_A]: ['exercises:read'] })
    const handler = createHandler(deps({ fetchImpl, now: (() => { let t = 0; return () => (t += 61_000) })() }))
    // when
    const failed = await handler(rpc(TOKEN_A))
    vi.restoreAllMocks()
    const statuses: number[] = []
    for (let i = 0; i < 9; i++) statuses.push((await handler(rpc(TOKEN_A))).status)
    // then
    expect(failed.status).toBe(500)
    expect(close).toHaveBeenCalled()
    expect(statuses).not.toContain(503)
  })

  it('should_answer502_when_discoveryReturnsAMalformedBody', async () => {
    // given: the API answers 200 with an object that is not a token description
    const fetchImpl = (() => Promise.resolve(json({}))) as unknown as typeof fetch
    // when
    const response = await createHandler(deps({ fetchImpl }))(rpc(TOKEN_A))
    // then
    expect(response.status).toBe(502)
  })

  it('should_keepTheTokenOutOfTheLog_when_aRequestIsNotFound', async () => {
    // given: a client that put its token in the path
    const { fetchImpl } = api({})
    const d = deps({ fetchImpl })
    // when
    const response = await createHandler(d)(new Request('https://app.reprise.fyi/rpr_live_SECRETxyz', { method: 'POST' }))
    // then
    expect(response.status).toBe(404)
    expect(d.lines.join('\n')).not.toContain('SECRETxyz')
  })

  it('should_serveProtectedResourceMetadata_when_getWellKnown', async () => {
    const handler = createHandler(deps({ fetchImpl: api({}).fetchImpl }))
    for (const path of ['/.well-known/oauth-protected-resource/mcp', '/.well-known/oauth-protected-resource']) {
      const ok = await handler(new Request(`https://app.reprise.fyi${path}`))
      expect(ok.status).toBe(200)
      expect(((await ok.json()) as { resource: string }).resource).toBe('https://app.reprise.fyi/mcp')
      const post = await handler(new Request(`https://app.reprise.fyi${path}`, { method: 'POST' }))
      expect(post.status).toBe(405)
      expect(post.headers.get('allow')).toBe('GET')
      expect((await handler(new Request(`https://evil.example${path}`))).status).toBe(403)
    }
  })

  it('should_challengeWithMetadata_when_noBearer', async () => {
    const response = await createHandler(deps({ fetchImpl: api({}).fetchImpl }))(rpc(undefined))
    expect(response.headers.get('www-authenticate')).toBe(
      'Bearer resource_metadata="https://reprise.example/.well-known/oauth-protected-resource/mcp"',
    )
  })

  it('should_acceptOAuthBearer_when_apiKnowsIt', async () => {
    const oat = 'rpr_oat_OOOOOOOOsecretO'
    const d = deps({ fetchImpl: api({ [oat]: ['exercises:read'] }).fetchImpl })
    const response = await createHandler(d)(rpc(oat))
    expect(response.status).toBe(200)
    expect(d.lines[0]).toMatch(/rpr_oat_OOOOOOOO$/)
    expect(d.lines.join('\n')).not.toContain('secretO')
  })

  it('should_answer401_when_toolCallHitsUpstream401', async () => {
    // given: Review Focus 4 - discovery works, then the token expires before the tool's REST call
    const oat = 'rpr_oat_EXPIRED0secret'
    let discoveries = 0
    const fetchImpl = vi.fn((input: string | URL | Request) => {
      const url = String(input instanceof Request ? input.url : input)
      if (url.endsWith('/api-tokens/current')) {
        discoveries++
        return Promise.resolve(current(['exercises:read']))
      }
      return Promise.resolve(json({ code: 'UNAUTHENTICATED' }, 401))
    }) as unknown as typeof fetch
    const handler = createHandler(deps({ fetchImpl }))
    const call = JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'search_exercises', arguments: {} } })
    // when
    const response = await handler(rpc(oat, { body: call }))
    // then
    expect(response.status).toBe(401)
    expect(response.headers.get('www-authenticate')).toBe(`Bearer error="invalid_token", resource_metadata="${METADATA}"`)
    // when: the next request
    await handler(rpc(oat))
    // then: the cache entry was dropped, so discovery ran again
    expect(discoveries).toBe(2)
  })

  it('should_answer401_when_batchedToolCallsHitUpstream401', async () => {
    // given: a JSON-RPC batch of two tool calls, and the token expires before either REST call
    const oat = 'rpr_oat_EXPIRED1secret'
    const fetchImpl = vi.fn((input: string | URL | Request) => {
      const url = String(input instanceof Request ? input.url : input)
      if (url.endsWith('/api-tokens/current')) return Promise.resolve(current(['exercises:read']))
      return Promise.resolve(json({ code: 'UNAUTHENTICATED' }, 401))
    }) as unknown as typeof fetch
    const handler = createHandler(deps({ fetchImpl }))
    const call = (id: number) => ({ jsonrpc: '2.0', id, method: 'tools/call', params: { name: 'search_exercises', arguments: {} } })
    // when
    const response = await handler(rpc(oat, { body: JSON.stringify([call(1), call(2)]) }))
    // then
    expect(response.status).toBe(401)
    expect(response.headers.get('www-authenticate')).toBe(`Bearer error="invalid_token", resource_metadata="${METADATA}"`)
  })

  it('should_boundScopeCache_when_tokenExpiresSoon', async () => {
    // given: the token expires in 5 s
    let now = 1_000_000
    let discoveries = 0
    const fetchImpl = vi.fn(() => {
      discoveries++
      return Promise.resolve(current(['exercises:read'], new Date(now + 5_000).toISOString()))
    }) as unknown as typeof fetch
    const handler = createHandler(deps({ fetchImpl, now: () => now }))
    // when / then
    await handler(rpc('rpr_oat_SOON0000secret'))
    now += 4_000
    await handler(rpc('rpr_oat_SOON0000secret'))
    expect(discoveries).toBe(1)
    now += 2_000
    await handler(rpc('rpr_oat_SOON0000secret'))
    expect(discoveries).toBe(2)
  })
})
