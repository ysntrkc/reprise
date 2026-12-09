import { parseProblem, ProblemError } from './problem'

export type StoredTokens = { accessToken: string; refreshToken: string }

/**
 * The client's only view of storage. A port rather than a Dexie import, so this file stays free of
 * persistence concerns and the tests can drive it with a plain object.
 */
export type TokenStore = {
  read(): Promise<StoredTokens | null>
  write(tokens: StoredTokens): Promise<void>
  clear(): Promise<void>
}

/** The session is genuinely over: the server rejected the refresh token itself. */
export class SessionExpiredError extends Error {
  constructor() {
    super('Session expired')
    this.name = 'SessionExpiredError'
  }
}

export type DownloadResponse = { blob: Blob; filename: string | null }

export type ApiClient = {
  request<T>(path: string, init?: RequestInit): Promise<T>
  publicRequest<T>(path: string, init?: RequestInit): Promise<T>
  download(path: string, init?: RequestInit): Promise<DownloadResponse>
}

async function readBody(response: Response): Promise<unknown> {
  const text = await response.text()
  if (text.length === 0) return undefined
  try {
    return JSON.parse(text)
  } catch {
    return text
  }
}

function attachmentFilename(response: Response): string | null {
  const disposition = response.headers.get('Content-Disposition')
  if (disposition === null) return null

  const quoted = /(?:^|;)\s*filename="([^"]+)"(?:;|$)/i.exec(disposition)
  if (quoted !== null) return quoted[1] ?? null

  const unquoted = /(?:^|;)\s*filename=([^;\s]+)(?:;|$)/i.exec(disposition)
  return unquoted?.[1] ?? null
}

export function createApiClient(options: { baseUrl: string; tokens: TokenStore }): ApiClient {
  const { baseUrl, tokens } = options

  /**
   * The single-flight slot. While a refresh is in flight, every other 401 awaits *this* promise
   * instead of starting its own: the API rotates refresh tokens, so a second concurrent refresh
   * would invalidate the first and end the session.
   *
   * Filled synchronously, before the first await inside `refresh`. Assigning after an await would
   * leave a window in which three concurrent 401s all see `null` and all start a refresh.
   */
  let inFlightRefresh: Promise<StoredTokens> | null = null

  /**
   * The same guard between tabs. The slot above is per tab, and two tabs share one token store, so
   * both would otherwise spend the same refresh token; the server reads the second use as theft
   * and ends every session. Web Locks is in Safari from 15.4; where it is missing the slot is all
   * there is, as before.
   */
  function withRefreshLock<T>(work: () => Promise<T>): Promise<T> {
    const locks = typeof navigator === 'undefined' ? undefined : navigator.locks
    return locks ? locks.request('reprise-refresh', work) : work()
  }

  /** `refused` is the access token the 401 was given for; null when the request carried none. */
  function refresh(refused: string | null): Promise<StoredTokens> {
    return withRefreshLock(() => refreshLocked(refused))
  }

  async function refreshLocked(refused: string | null): Promise<StoredTokens> {
    const current = await tokens.read()
    if (!current) throw new SessionExpiredError()
    // Read inside the lock: a different access token means another tab refreshed while this one
    // waited, and its tokens are the fresh ones. Refreshing again would spend them for nothing.
    if (refused !== null && current.accessToken !== refused) return current

    const response = await fetch(`${baseUrl}/auth/refresh`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken: current.refreshToken }),
      // A refresh that hangs would hold the cross-tab lock, and every other tab's refresh would
      // wait behind it. Past the deadline it fails like any network error: the session is kept.
      signal: AbortSignal.timeout(15_000),
    })

    // Only a refusal ends the session. A 5xx is the server failing to judge the token at all — a
    // restart behind the proxy, a database timeout — and clearing on it would sign the user out
    // mid-workout and drop this device's push subscription over a fault that passes by itself.
    if (response.status === 400 || response.status === 401) {
      await tokens.clear()
      throw new SessionExpiredError()
    }
    if (!response.ok) {
      throw new ProblemError(
        parseProblem(response.status, await readBody(response), response.headers.get('Retry-After')),
      )
    }

    const body = (await response.json()) as { accessToken: string; refreshToken: string }
    const next = { accessToken: body.accessToken, refreshToken: body.refreshToken }
    await tokens.write(next)
    return next
  }

  function refreshOnce(refused: string | null): Promise<StoredTokens> {
    inFlightRefresh ??= refresh(refused).finally(() => {
      inFlightRefresh = null
    })
    return inFlightRefresh
  }

  async function send(path: string, init: RequestInit, token: string | null): Promise<Response> {
    const headers = new Headers(init.headers)
    if (token) headers.set('Authorization', `Bearer ${token}`)
    if (
      init.body !== undefined &&
      !(init.body instanceof FormData) &&
      !headers.has('Content-Type')
    ) {
      headers.set('Content-Type', 'application/json')
    }
    return fetch(`${baseUrl}${path}`, { ...init, headers })
  }

  async function authenticatedResponse(path: string, init: RequestInit): Promise<Response> {
    const stored = await tokens.read()
    let response = await send(path, init, stored?.accessToken ?? null)

    if (response.status === 401) {
      const refreshed = await refreshOnce(stored?.accessToken ?? null)
      response = await send(path, init, refreshed.accessToken)
      if (response.status === 401) {
        await tokens.clear()
        throw new SessionExpiredError()
      }
    }

    return response
  }

  async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
    const response = await authenticatedResponse(path, init)

    const body = await readBody(response)
    if (!response.ok) {
      throw new ProblemError(parseProblem(response.status, body, response.headers.get('Retry-After')))
    }
    return body as T
  }

  async function publicRequest<T>(path: string, init: RequestInit = {}): Promise<T> {
    const response = await send(path, init, null)
    const body = await readBody(response)
    if (!response.ok) {
      throw new ProblemError(parseProblem(response.status, body, response.headers.get('Retry-After')))
    }
    return body as T
  }

  async function download(path: string, init: RequestInit = {}): Promise<DownloadResponse> {
    const response = await authenticatedResponse(path, init)
    if (!response.ok) {
      const body = await readBody(response)
      throw new ProblemError(parseProblem(response.status, body, response.headers.get('Retry-After')))
    }

    return { blob: await response.blob(), filename: attachmentFilename(response) }
  }

  return { request, publicRequest, download }
}
