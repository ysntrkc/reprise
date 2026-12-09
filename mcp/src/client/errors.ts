import type { CallToolResult } from '@modelcontextprotocol/server'

export type ApiErrorKind = 'http' | 'redirect' | 'network' | 'malformed'

export interface FieldError {
  readonly field: string
  readonly message: string
}

export type ApiMethod = 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE'

export interface ApiErrorInit {
  readonly kind: ApiErrorKind
  /** The HTTP method of the failed call; any method but GET is a write that may have happened. */
  readonly method?: ApiMethod
  readonly status?: number
  readonly code?: string
  readonly detail?: string
  readonly fieldErrors?: readonly FieldError[]
  readonly retryAfterSeconds?: number
}

/**
 * A failed REST call. Carries only fields safe to show a model: never the token, the request
 * headers or the raw problem body.
 */
export class ApiError extends Error {
  readonly kind: ApiErrorKind
  readonly method: ApiMethod
  readonly status: number | undefined
  readonly code: string | undefined
  readonly detail: string | undefined
  readonly fieldErrors: readonly FieldError[]
  readonly retryAfterSeconds: number | undefined

  constructor(init: ApiErrorInit) {
    super(`Reprise API ${init.kind} error${init.status ? ` (${String(init.status)})` : ''}`)
    this.name = 'ApiError'
    this.kind = init.kind
    this.method = init.method ?? 'GET'
    this.status = init.status
    this.code = init.code
    this.detail = init.detail
    this.fieldErrors = init.fieldErrors ?? []
    this.retryAfterSeconds = init.retryAfterSeconds
  }
}

const MAX_SERVER_TEXT = 200

function clip(value: string): string {
  const flat = value.replace(/\s+/g, ' ').trim()
  return flat.length > MAX_SERVER_TEXT ? `${flat.slice(0, MAX_SERVER_TEXT)}...` : flat
}

function badRequest(error: ApiError): string {
  if (error.fieldErrors.length > 0) {
    const fields = error.fieldErrors
      .slice(0, 5)
      .map((e) => `${clip(e.field)}: ${clip(e.message)}`)
      .join('; ')
    return `The request was rejected as invalid. ${fields}.`
  }
  if (error.detail) return `The request was rejected as invalid: ${clip(error.detail)}`
  return 'The request was rejected as invalid.'
}

function forbidden(error: ApiError, requiredScope: string | undefined): string {
  if (error.code === 'FEATURE_DISABLED') {
    return 'This feature is disabled on the Reprise server. This is not a token problem; an operator enables write tools with the server switch (app.features.mcp-write-tools).'
  }
  const scope = requiredScope ? ` (${requiredScope})` : ''
  return `This token lacks the scope${scope} this tool needs. Create a token with that scope in Reprise Settings.`
}

function conflict(error: ApiError): string {
  if (error.code === 'DUPLICATE_RESOURCE') {
    // The same code covers a repeated id and a taken measurement date, so the server's reason leads.
    if (error.detail) {
      return `The Reprise API refused this as a duplicate: ${clip(error.detail)}. If this repeats an earlier call, that call may have been saved — check with list_workout_sessions, list_body_measurements, list_routines, list_symptoms or search_exercises if you have them, otherwise in the Reprise app, before retrying.`
    }
    return 'A record with this id already exists — the earlier call may have been saved. Check with list_workout_sessions, list_body_measurements, list_routines, list_symptoms or search_exercises if you have them, otherwise in the Reprise app, before retrying.'
  }
  if (error.code === 'VERSION_CONFLICT') return 'The record changed since it was read; nothing was written.'
  const base = 'The request conflicts with the current data'
  return error.detail ? `${base}: ${clip(error.detail)}` : `${base}.`
}

function refused(error: ApiError): string {
  const base = 'The Reprise API refused this'
  return error.detail ? `${base}: ${clip(error.detail)}` : `${base}.`
}

function serverError(error: ApiError, status: number): string {
  if (error.method !== 'GET') {
    return `The Reprise API had a server error (${String(status)}). The write may or may not have been saved — check before retrying.`
  }
  return `The Reprise API had a server error (${String(status)}). It was retried once; try again later.`
}

function networkFailure(error: ApiError): string {
  if (error.method !== 'GET') {
    return 'The request may not have reached the Reprise API, so the write may or may not have been saved — check before retrying. Check your network connection and MCP_API_BASE_URL.'
  }
  return 'The request may not have reached the Reprise API. Check your network connection and MCP_API_BASE_URL.'
}

function rateLimited(seconds: number | undefined): string {
  if (seconds === undefined) return 'Rate limited by the Reprise API. Wait a little before trying again.'
  const unit = seconds === 1 ? 'second' : 'seconds'
  return `Rate limited by the Reprise API. Try again in ${String(seconds)} ${unit}.`
}

function httpMessage(error: ApiError, requiredScope: string | undefined): string {
  const status = error.status ?? 0
  if (status === 400) return badRequest(error)
  if (status === 401) {
    return 'The API token is invalid, revoked or expired. Create a new token in Reprise Settings and restart the MCP server with it.'
  }
  if (status === 403) return forbidden(error, requiredScope)
  if (status === 404) return 'Not found, or not visible to this account.'
  if (status === 409) return conflict(error)
  if (status === 422) return refused(error)
  if (status === 429) return rateLimited(error.retryAfterSeconds)
  if (status >= 500) return serverError(error, status)
  return `The Reprise API answered with an unexpected status (${String(status)}).`
}

function message(error: unknown, requiredScope: string | undefined): string {
  if (!(error instanceof ApiError)) return 'An unexpected error occurred while calling the Reprise API.'
  switch (error.kind) {
    case 'redirect':
      return 'The API answered with a redirect, which is refused so the token is never forwarded. Check MCP_API_BASE_URL.'
    case 'network':
      return networkFailure(error)
    case 'malformed':
      return 'The Reprise API sent an unexpected response that could not be read.'
    case 'http':
      return httpMessage(error, requiredScope)
  }
}

/** Turns any failure into an MCP tool result; never throws and never echoes raw JSON or secrets. */
export function toolError(error: unknown, requiredScope?: string): CallToolResult {
  return { content: [{ type: 'text', text: message(error, requiredScope) }], isError: true }
}
