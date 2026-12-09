/**
 * RFC 9457 Problem Details, plus the two additions this API makes: an `errors` array for field
 * violations and a `traceId` (`CLAUDE.md`, API Conventions).
 *
 * Nothing here trusts the body. A gateway can answer HTML, a proxy can truncate JSON, and a future
 * server can add a field — all three must produce a usable Problem rather than an exception thrown
 * from inside the fetch wrapper, because the user's only alternative to a bad message is no message.
 */
export type FieldError = { field: string; message: string }

export type Problem = {
  status: number
  type?: string
  title: string
  detail: string
  code?: string
  traceId?: string
  retryAfterSeconds?: number
  errors: FieldError[]
}

function asString(value: unknown): string | undefined {
  return typeof value === 'string' && value.length > 0 ? value : undefined
}

function parseFieldErrors(value: unknown): FieldError[] {
  if (!Array.isArray(value)) return []
  return value.flatMap((entry) => {
    if (typeof entry !== 'object' || entry === null) return []
    const field = asString((entry as Record<string, unknown>).field)
    const message = asString((entry as Record<string, unknown>).message)
    return field && message ? [{ field, message }] : []
  })
}

function nonNegativeSafeInteger(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isSafeInteger(value) && value >= 0 ? value : undefined
}

export function parseProblem(status: number, body: unknown, retryAfterHeader?: string | null): Problem {
  const document = typeof body === 'object' && body !== null ? (body as Record<string, unknown>) : {}
  const retryAfterSeconds =
    nonNegativeSafeInteger(document.retryAfterSeconds) ??
    nonNegativeSafeInteger(retryAfterHeader?.trim() ? Number(retryAfterHeader) : undefined)

  return {
    status,
    type: asString(document.type),
    title: asString(document.title) ?? `Request failed with status ${status}`,
    detail:
      asString(document.detail) ??
      asString(document.title) ??
      `The server returned an unexpected response (HTTP ${status}).`,
    code: asString(document.code),
    traceId: asString(document.traceId),
    retryAfterSeconds,
    errors: parseFieldErrors(document.errors),
  }
}

export class ProblemError extends Error {
  readonly problem: Problem

  constructor(problem: Problem) {
    super(problem.detail)
    this.name = 'ProblemError'
    this.problem = problem
  }
}
