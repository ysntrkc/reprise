import { createHash } from 'node:crypto'
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/server'
import { ApiError } from '../client/errors.js'
import { RepriseClient } from '../client/RepriseClient.js'
import { buildServer } from '../server.js'
import { effectiveScopes, parseCurrentToken } from '../startup.js'
import type { HttpConfig } from './config.js'
import { bearerToken, challenge, hostAllowed, isJsonContentType, originAllowed, plain, tokenLabel } from './guards.js'
import { ConcurrencyGate, RateLimiter } from './limits.js'
import { isMetadataPath, metadataUrl, protectedResourceMetadata } from './oauthMetadata.js'
import { ScopeCache } from './scopeCache.js'

export const LIMITS = {
  maxBodyBytes: 1_048_576,
  maxInFlight: 8,
  perTokenPerMinute: 60,
  scopeTtlMs: 60_000,
  maxTrackedTokens: 1024,
  requestDeadlineMs: 60_000,
} as const

export interface HandlerDeps {
  readonly config: HttpConfig
  readonly fetchImpl: typeof fetch
  readonly now: () => number
  readonly log: (line: string) => void
  /** Hard bound on one request, so a never-answered batch cannot pin a slot. Defaults to LIMITS. */
  readonly requestDeadlineMs?: number
}

function digest(token: string): string {
  return createHash('sha256').update(token).digest('hex')
}

function declaredLength(request: Request): number {
  const raw = request.headers.get('content-length')
  return raw == null || !/^\d+$/.test(raw) ? 0 : Number(raw)
}

async function withDeadline(work: Promise<Response>, ms: number): Promise<Response> {
  let timer: ReturnType<typeof setTimeout> | undefined
  const expiry = new Promise<Response>((resolve) => {
    timer = setTimeout(() => resolve(plain(504, 'The request took too long; a write may or may not have been saved, so check before retrying.')), ms)
  })
  try {
    return await Promise.race([work, expiry])
  } finally {
    clearTimeout(timer)
  }
}

/**
 * Stateless Streamable HTTP: every POST gets its own client (holding only the caller's token),
 * its own `McpServer` and its own transport, all closed when the request ends. Nothing that
 * carries a credential outlives the request.
 */
export function createHandler(deps: HandlerDeps): (request: Request) => Promise<Response> {
  const gate = new ConcurrencyGate(LIMITS.maxInFlight)
  const limiter = new RateLimiter(LIMITS.perTokenPerMinute, 60_000, LIMITS.maxTrackedTokens, deps.now)
  const scopes = new ScopeCache(LIMITS.scopeTtlMs, LIMITS.maxTrackedTokens, deps.now)

  async function discover(client: RepriseClient, key: string): Promise<ReadonlySet<string> | Response> {
    const cached = scopes.get(key)
    if (cached !== undefined) return cached
    try {
      const current = parseCurrentToken(await client.get<unknown>('/api-tokens/current'))
      if (current === undefined) return plain(502, 'Unexpected response from the Reprise API.')
      const granted = effectiveScopes(current)
      const expiresAtMs = current.expiresAt == null ? Number.NaN : Date.parse(current.expiresAt)
      scopes.set(key, granted, Number.isFinite(expiresAtMs) ? expiresAtMs : undefined)
      return granted
    } catch (error) {
      if (error instanceof ApiError && error.kind === 'http' && error.status === 401) {
        return challenge(metadataUrl(deps.config), true)
      }
      return plain(502, 'The Reprise API could not be reached.')
    }
  }

  async function serve(request: Request, token: string, key: string): Promise<Response> {
    // an upstream 401 during a tool call is an expired or revoked token; clients only refresh on an HTTP 401
    let unauthorized = false
    const watched: typeof fetch = async (input, init) => {
      const response = await deps.fetchImpl(input, init)
      if (response.status === 401) unauthorized = true
      return response
    }
    const client = new RepriseClient(deps.config.baseUrl, token, watched, deps.now)
    const granted = await discover(client, key)
    if (granted instanceof Response) return granted
    const server = buildServer(client, granted)
    const transport = new WebStandardStreamableHTTPServerTransport({
      sessionIdGenerator: undefined,
      enableJsonResponse: true,
      maxRequestBodySize: LIMITS.maxBodyBytes,
    })
    try {
      await server.connect(transport)
      const response = await withDeadline(transport.handleRequest(request), deps.requestDeadlineMs ?? LIMITS.requestDeadlineMs)
      if (unauthorized) {
        scopes.delete(key)
        return challenge(metadataUrl(deps.config), true)
      }
      return response
    } finally {
      await server.close().catch(() => undefined)
    }
  }

  function refuse(request: Request, url: URL): Response | undefined {
    if (url.pathname !== deps.config.publicUrl.pathname) return plain(404, 'Not found.')
    if (!hostAllowed(url, deps.config.publicUrl)) return plain(403, 'Host not allowed.')
    if (!originAllowed(request.headers.get('origin'), deps.config.publicUrl)) return plain(403, 'Origin not allowed.')
    if (request.method !== 'POST') return plain(405, 'Method not allowed.', { allow: 'POST' })
    return undefined
  }

  function refuseBody(request: Request): Response | undefined {
    if (!isJsonContentType(request.headers.get('content-type'))) return plain(415, 'Send application/json.')
    if (declaredLength(request) > LIMITS.maxBodyBytes) return plain(413, 'Request body too large.')
    return undefined
  }

  async function route(request: Request, url: URL, setLabel: (label: string) => void): Promise<Response> {
    if (url.pathname === '/healthz' && request.method === 'GET') return plain(200, 'ok')
    if (isMetadataPath(url.pathname, deps.config.publicUrl)) {
      if (!hostAllowed(url, deps.config.publicUrl)) return plain(403, 'Host not allowed.')
      if (request.method !== 'GET') return plain(405, 'Method not allowed.', { allow: 'GET' })
      return protectedResourceMetadata(deps.config)
    }
    const refused = refuse(request, url)
    if (refused !== undefined) return refused
    const token = bearerToken(request.headers.get('authorization'))
    if (token === undefined) return challenge(metadataUrl(deps.config))
    setLabel(tokenLabel(token))
    const badBody = refuseBody(request)
    if (badBody !== undefined) return badBody
    const key = digest(token)
    const wait = limiter.hit(key)
    if (wait > 0) return plain(429, 'Too many requests.', { 'retry-after': String(wait) })
    if (!gate.tryEnter()) return plain(503, 'Busy; retry shortly.', { 'retry-after': '1' })
    try {
      return await serve(request, token, key)
    } finally {
      gate.leave()
    }
  }

  return async (request) => {
    const started = deps.now()
    const url = new URL(request.url)
    let label = '-'
    const response = await route(request, url, (l) => (label = l)).catch(() => plain(500, 'Internal error.'))
    // the 30 s healthcheck would otherwise write about 2,900 lines a day
    if (url.pathname === '/healthz' && request.method === 'GET') return response
    deps.log(`${request.method} ${response.status === 404 ? '-' : url.pathname} ${String(response.status)} ${String(deps.now() - started)}ms ${label}`)
    return response
  }
}
