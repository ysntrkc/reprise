import { enqueue } from '../../db/outbox'
import { uuidv7 } from '../../lib/uuidv7'
import type { RepriseDb } from '../../db/schema'
import type { SessionDraft } from './types'
import { parseMirroredSession } from './mirror'
import { parseSessionDraft } from './validate'

/** BR-03. Measured from the stored `completedAt`, which on this path is the client's own stamp. */
export const REOPEN_WINDOW_MS = 48 * 60 * 60 * 1000

/**
 * Every write lands in the mirror and the outbox in a single Dexie transaction — `enqueue` opens
 * it and Dexie joins the nested one, so the two commit or roll back together. The session analogue
 * of `features/routine/writes.ts`, one level deeper in the aggregate.
 *
 * Validation runs **before** the transaction. A draft that would be refused `MALFORMED` by the
 * push endpoint must never reach the queue, because that reason is permanent: it dead-letters
 * instead of retrying, and the work is never sent.
 */
async function write(
  db: RepriseDb,
  id: string,
  draft: SessionDraft,
  baseVersion: number | null,
  now: string,
): Promise<void> {
  const validated = parseSessionDraft(draft)

  await db.transaction('rw', db.workoutSessions, db.outbox, async () => {
    await db.workoutSessions.put({
      id,
      version: baseVersion ?? 0,
      updatedAt: now,
      deletedAt: null,
      clientUpdatedAt: now,
      data: { ...validated },
    })
    await enqueue(db, {
      entityType: 'WORKOUT_SESSION',
      entityId: id,
      operation: 'UPSERT',
      baseVersion,
      clientUpdatedAt: now,
      queuedAt: now,
      payload: { ...validated },
    })
  })
}

export async function createSession(
  db: RepriseDb,
  draft: SessionDraft,
  now: string,
): Promise<string> {
  // Key Decision 1: the client mints the key, so the row keeps its identity across the boundary.
  const id = uuidv7()
  // baseVersion null asserts "this row is new". A 0 would claim a server version never seen.
  await write(db, id, draft, null, now)
  return id
}

export async function updateSession(
  db: RepriseDb,
  id: string,
  draft: SessionDraft,
  now: string,
  baseVersion: number,
): Promise<void> {
  const existing = await db.workoutSessions.get(id)
  // An edit to a row that is not there means the caller is confused, not that the row is gone on
  // purpose — unlike a delete, there is no idempotent reading of "update something absent".
  if (!existing) throw new Error(`No local session ${id}`)
  // The version an edit asserts is the one the form was filled from, which only the caller knows.
  // Reading the row's current version here would assert the user based their edit on data they
  // were never shown, which is exactly how a pulled change gets silently overwritten with no
  // conflict raised.
  await write(db, id, draft, baseVersion, now)
}

/**
 * `DRAFT → COMPLETED`, expressed as a field change rather than a call to
 * `POST /workout-sessions/{id}/complete`.
 *
 * The outbox's unit is an aggregate `UPSERT`; there is no way to queue a route call. The contract
 * permits this — `PUT` carries both `status` and `completedAt` — and `completedAt` is stamped by
 * the caller from the server-offset-corrected clock rather than read here.
 */
export async function completeSession(
  db: RepriseDb,
  id: string,
  now: string,
  baseVersion: number,
  perceivedEffort: number | null,
): Promise<void> {
  const existing = await db.workoutSessions.get(id)
  if (!existing) throw new Error(`No local session ${id}`)
  // Parsed, not cast: a session pulled from the server carries `undefined` where this draft type
  // says `null`, and `parseSessionDraft` below refuses those. See `mirror.ts`.
  const current = parseMirroredSession(existing.data)

  await write(
    db,
    id,
    {
      ...current,
      status: 'COMPLETED',
      completedAt: now,
      // Absent leaves whatever the session already carries, matching the governed route.
      perceivedEffort: perceivedEffort ?? current.perceivedEffort,
    },
    baseVersion,
    now,
  )
}

/**
 * BR-03's client-side gate. The server now enforces the same window on replace
 * (`SessionStateMachine.requireReplaceAllowed`), judged at `reopenedAt`.
 */
export function canReopen(completedAt: string | null, now: string): boolean {
  if (completedAt === null) return false
  return Date.parse(now) - Date.parse(completedAt) <= REOPEN_WINDOW_MS
}

export async function reopenSession(
  db: RepriseDb,
  id: string,
  now: string,
  baseVersion: number,
): Promise<void> {
  const existing = await db.workoutSessions.get(id)
  if (!existing) throw new Error(`No local session ${id}`)
  // Parsed, not cast: a session pulled from the server carries `undefined` where this draft type
  // says `null`, and `parseSessionDraft` below refuses those. See `mirror.ts`.
  const current = parseMirroredSession(existing.data)

  if (!canReopen(current.completedAt, now)) {
    throw new Error('A session can only be reopened within 48 hours of completing it')
  }

  // The FIRST unsynced reopen is kept: the server still holds the completion it reopened, and a
  // later local reopen of a local re-completion would be judged against that older one.
  await write(
    db,
    id,
    { ...current, status: 'DRAFT', completedAt: null, reopenedAt: current.reopenedAt ?? now },
    baseVersion,
    now,
  )
}

/**
 * Removes the local row and queues the delete, in one transaction so a reload cannot land between
 * them and see a mirror and a queue that disagree.
 *
 * The row is not tombstoned locally, for the reason `deleteRoutine` documents: tombstones are how
 * the *server* propagates a delete to other devices, and the client's mirror is a cache that `pull`
 * already hard-deletes from. `MirroredRow.deletedAt` mirrors the server's column and is never set
 * by the client.
 */
export async function deleteSession(db: RepriseDb, id: string, now: string): Promise<void> {
  // Unlike updateSession, this reads the version off the row rather than taking it as a parameter.
  // A delete is a whole-object act — it asserts nothing about field values the user was shown, so
  // there is no "version the form was based on" for it to go stale against.
  const existing = await db.workoutSessions.get(id)
  // A delete against a missing row is a no-op on purpose: the delete may simply have already been
  // applied, so there is nothing confused about it the way there would be for an update.
  if (!existing) return

  await db.transaction('rw', db.workoutSessions, db.outbox, async () => {
    await db.workoutSessions.delete(id)
    await enqueue(db, {
      entityType: 'WORKOUT_SESSION',
      entityId: id,
      operation: 'DELETE',
      // The version the delete is judged against. The server answers a delete with none as a
      // mismatch against the live copy, which costs a round trip to settle.
      baseVersion: existing.version,
      clientUpdatedAt: now,
      queuedAt: now,
    })
  })
}

/**
 * The user's own changes, kept after the server refused their reopen (`REOPEN_WINDOW_CLOSED`):
 * completed again at the server's own `completedAt`, which makes the replace an edit of a completed
 * session rather than a reopen, so the same refusal cannot come back.
 */
export function leftCompleted(localPayload: unknown, serverPayload: unknown): SessionDraft {
  const local = parseMirroredSession(localPayload as Record<string, unknown>)
  const completedAt = (serverPayload as { completedAt?: string | null } | null)?.completedAt
  if (completedAt == null) throw new Error('The server copy carries no completion time')
  return parseSessionDraft({ ...local, status: 'COMPLETED', completedAt, reopenedAt: null })
}

