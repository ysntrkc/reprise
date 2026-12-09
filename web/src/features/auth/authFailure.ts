import { type FieldError, ProblemError } from '../../api/problem'

export type AuthFailure =
  | { kind: 'rate'; retryAfterSeconds: number }
  | { kind: 'network' }
  | { kind: 'problem'; detail: string; status: number; fieldErrors: FieldError[] }

/** Converts the intentionally broad fetch boundary into the states auth screens can render. */
export function classifyAuthFailure(caught: unknown): AuthFailure {
  if (!(caught instanceof ProblemError)) return { kind: 'network' }

  const { problem } = caught
  if (problem.status === 429) return { kind: 'rate', retryAfterSeconds: problem.retryAfterSeconds ?? 60 }
  if (problem.status >= 500 && problem.traceId === undefined && problem.type === undefined) {
    return { kind: 'network' }
  }
  return {
    kind: 'problem',
    detail: problem.detail,
    status: problem.status,
    fieldErrors: problem.errors,
  }
}
