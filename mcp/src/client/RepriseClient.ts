import { ApiError, type ApiMethod, type FieldError } from './errors.js'

type QueryValue = string | number | boolean | undefined

const MAX_ATTEMPTS = 2

/** Upper bound on one REST call, so a stalled API never holds a tool call (or an HTTP request slot) open. */
const DEFAULT_TIMEOUT_MS = 30_000

function parseRetryAfter(header: string | null, now: () => number): number | undefined {
  const value = header?.trim()
  if (!value) return undefined
  if (/^\d+$/.test(value)) return Number(value)
  if (!/[a-z]/i.test(value)) return undefined
  const at = Date.parse(value)
  if (Number.isNaN(at)) return undefined
  return Math.max(0, Math.ceil((at - now()) / 1000))
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function fieldErrors(value: unknown): FieldError[] {
  if (!Array.isArray(value)) return []
  const out: FieldError[] = []
  for (const item of value as unknown[]) {
    if (isRecord(item) && typeof item['field'] === 'string' && typeof item['message'] === 'string') {
      out.push({ field: item['field'], message: item['message'] })
    }
  }
  return out
}

async function problemFrom(response: Response, method: ApiMethod, now: () => number): Promise<ApiError> {
  let body: unknown
  try {
    body = JSON.parse(await response.text())
  } catch {
    body = undefined
  }
  const problem = isRecord(body) ? body : {}
  const code = problem['code']
  const detail = problem['detail']
  const retryAfterSeconds = parseRetryAfter(response.headers.get('retry-after'), now)
  return new ApiError({
    kind: 'http',
    method,
    status: response.status,
    ...(typeof code === 'string' ? { code } : {}),
    ...(typeof detail === 'string' ? { detail } : {}),
    fieldErrors: fieldErrors(problem['errors']),
    ...(retryAfterSeconds !== undefined ? { retryAfterSeconds } : {}),
  })
}

function isRedirect(response: Response): boolean {
  return response.type === 'opaqueredirect' || (response.status >= 300 && response.status < 400)
}

export interface PostOptions {
  /** Sent as a bare decimal `If-Match`; the server parses the header as an integer, not an ETag. */
  readonly ifMatch?: number
  readonly query?: Readonly<Record<string, QueryValue>>
}

/**
 * REST client. GET retries a 5xx once; POST, PUT, PATCH and DELETE are writes and are sent exactly once, whatever
 * happens, because a repeat after a lost answer could store the record twice. Every call is abandoned after
 * 30 seconds and reported as a network failure. Fetch and clock are injected so tests never touch the network.
 */
export class RepriseClient {
  constructor(
    private readonly baseUrl: URL,
    private readonly token: string,
    private readonly fetchImpl: typeof fetch = fetch,
    private readonly now: () => number = Date.now,
    private readonly timeoutMs: number = DEFAULT_TIMEOUT_MS,
  ) {}

  async get<T>(path: string, query?: Readonly<Record<string, QueryValue>>): Promise<T> {
    const url = this.urlFor(path, query)
    for (let attempt = 1; ; attempt++) {
      const response = await this.send(url, 'GET')
      if (isRedirect(response)) throw new ApiError({ kind: 'redirect', method: 'GET', status: response.status })
      if (response.ok) return await this.parse<T>(response, 'GET')
      if (response.status >= 500 && attempt < MAX_ATTEMPTS) {
        // An unread body holds its connection until garbage collection; release it before retrying.
        // Not awaited: a cancel that never settles (a teed body, say) must not stall the retry.
        void response.body?.cancel().catch(() => undefined)
        continue
      }
      throw await problemFrom(response, 'GET', this.now)
    }
  }

  async post<T>(path: string, body: unknown, options: PostOptions = {}): Promise<T> {
    return this.write<T>('POST', path, body, options)
  }

  /** A full replacement; sent exactly once, like POST. */
  async put<T>(path: string, body: unknown, options: PostOptions = {}): Promise<T> {
    return this.write<T>('PUT', path, body, options)
  }

  /** A partial update; sent exactly once, like POST. */
  async patch<T>(path: string, body: unknown, options: PostOptions = {}): Promise<T> {
    return this.write<T>('PATCH', path, body, options)
  }

  /** A soft delete; sent exactly once. A 2xx answer carries no body, so nothing is parsed. */
  async delete(path: string, options: PostOptions = {}): Promise<void> {
    const url = this.urlFor(path, options.query)
    const response = await this.send(url, 'DELETE', this.ifMatchHeader(options))
    if (isRedirect(response)) throw new ApiError({ kind: 'redirect', method: 'DELETE', status: response.status })
    if (response.ok) {
      void response.body?.cancel().catch(() => undefined)
      return
    }
    throw await problemFrom(response, 'DELETE', this.now)
  }

  private async write<T>(method: 'POST' | 'PATCH' | 'PUT', path: string, body: unknown, options: PostOptions): Promise<T> {
    const url = this.urlFor(path, options.query)
    const response = await this.send(url, method, { 'content-type': 'application/json', ...this.ifMatchHeader(options) }, JSON.stringify(body))
    if (isRedirect(response)) throw new ApiError({ kind: 'redirect', method, status: response.status })
    if (response.ok) return await this.parse<T>(response, method)
    throw await problemFrom(response, method, this.now)
  }

  private ifMatchHeader(options: PostOptions): Record<string, string> {
    return options.ifMatch !== undefined ? { 'if-match': String(options.ifMatch) } : {}
  }

  private urlFor(path: string, query?: Readonly<Record<string, QueryValue>>): URL {
    const url = new URL(this.baseUrl)
    url.pathname = `${url.pathname.replace(/\/+$/, '')}/${path.replace(/^\/+/, '')}`
    url.search = ''
    for (const [key, value] of Object.entries(query ?? {})) {
      if (value !== undefined) url.searchParams.append(key, String(value))
    }
    return url
  }

  private async send(url: URL, method: ApiMethod, extraHeaders: Record<string, string> = {}, body?: string): Promise<Response> {
    try {
      return await this.fetchImpl(url, {
        method,
        redirect: 'manual',
        signal: AbortSignal.timeout(this.timeoutMs),
        headers: { authorization: `Bearer ${this.token}`, accept: 'application/json', ...extraHeaders },
        ...(body !== undefined ? { body } : {}),
      })
    } catch {
      throw new ApiError({ kind: 'network', method })
    }
  }

  private async parse<T>(response: Response, method: ApiMethod): Promise<T> {
    try {
      return JSON.parse(await response.text()) as T
    } catch {
      throw new ApiError({ kind: 'malformed', method, status: response.status })
    }
  }
}
