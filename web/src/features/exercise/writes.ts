import type { ApiClient } from '../../api/client'
import { OfflineError, requireOnline as requireConnection } from '../../api/offline'
import { uuidv7 } from '../../lib/uuidv7'
import type { LoggingKind } from '../session/types'

/**
 * The fields a user may set on their own exercise.
 *
 * `externalId`, `source` and `ownerId` are absent by construction, not filtered out later:
 * `externalId` is `@Null` server-side and identifies a catalogue row, and the server sets the other
 * two. A type that cannot express them is a stronger guarantee than a delete before sending.
 */
export type ExerciseDraft = {
  name: string
  defaultKind: LoggingKind
  force: string | null
  level: string | null
  mechanic: string | null
  equipment: string | null
  category: string | null
  primaryMuscles: string[]
  secondaryMuscles: string[]
  instructions: string[]
}

/**
 * The message is generic across create, update and delete: all three call `requireOnline()`, and a
 * user who tried to delete must not be told about "creating or changing". One accurate sentence
 * beats an operation parameter threaded through every call site.
 */
const NEEDS_CONNECTION = 'Exercise changes need a connection'

export { OfflineError }

/**
 * Used for exercise creation: drops nulls, blank strings, and empty arrays so default or absent
 * fields are omitted from the initial POST. Field clearing on edit is handled separately by `updateBody`.
 */
export function withoutBlanks(draft: ExerciseDraft): Record<string, unknown> {
  return Object.fromEntries(
    Object.entries(draft).filter(([, value]) => {
      if (value === null) return false
      if (typeof value === 'string') return value.trim().length > 0
      if (Array.isArray(value)) return value.length > 0
      return true
    }),
  )
}

const CLEARABLE_FIELDS = ['force', 'level', 'mechanic', 'equipment', 'category'] as const
type ClearableField = (typeof CLEARABLE_FIELDS)[number]

/**
 * An edit empties text fields via `clearFields` and empties lists by sending `[]`
 * (UpdateExerciseRequest). Dropping blanks was correct for create, but an edit
 * must tell the server to clear what the user removed.
 */
export function updateBody(draft: ExerciseDraft): Record<string, unknown> {
  const clearFields: ClearableField[] = []
  const body: Record<string, unknown> = {
    name: draft.name,
    defaultKind: draft.defaultKind,
    primaryMuscles: draft.primaryMuscles,
    secondaryMuscles: draft.secondaryMuscles,
    instructions: draft.instructions,
  }

  for (const key of CLEARABLE_FIELDS) {
    const value = draft[key]
    if (value === null || value.trim().length === 0) {
      clearFields.push(key)
    } else {
      body[key] = value.trim()
    }
  }

  if (clearFields.length > 0) {
    body.clearFields = clearFields
  }

  return body
}

function requireOnline(): void {
  requireConnection(NEEDS_CONNECTION)
}

/**
 * These three functions call REST directly and never touch `db.outbox`.
 *
 * `SyncEntityType.EXERCISE` is constructed `pushable = false` and `ExerciseSyncHandler.apply`
 * returns `forbidden()` unconditionally. A queued exercise mutation comes back `FORBIDDEN`, which
 * 5a's routing treats as permanent — it dead-letters rather than retrying, and the user's work is
 * gone. They also never write `db.exercises`: that mirror has exactly one writer, the pull path,
 * and a second one would race the feed. The caller triggers a pull on success instead (Task 7).
 */
export async function createExercise(api: ApiClient, draft: ExerciseDraft): Promise<string> {
  requireOnline()
  // Key Decision 1: the client mints the key. `CreateExerciseRequest.id` accepts it, and an id
  // already taken answers 409 — surfaced, never retried with a fresh id, because a collision at
  // UUIDv7 width means something is wrong that a retry would hide.
  const id = uuidv7()
  await api.request('/exercises', { method: 'POST', body: JSON.stringify({ id, ...withoutBlanks(draft) }) })
  return id
}

export async function updateExercise(
  api: ApiClient,
  id: string,
  draft: ExerciseDraft,
  version: number,
): Promise<void> {
  requireOnline()
  await api.request(`/exercises/${id}`, {
    method: 'PATCH',
    // A bare integer: the controller binds `@RequestHeader(IF_MATCH) Integer`. BR-07 makes it
    // mandatory, and an absent header is a 400.
    headers: { 'If-Match': String(version) },
    body: JSON.stringify(updateBody(draft)),
  })
}

export async function deleteExercise(api: ApiClient, id: string, version: number): Promise<void> {
  requireOnline()
  await api.request(`/exercises/${id}`, { method: 'DELETE', headers: { 'If-Match': String(version) } })
}
