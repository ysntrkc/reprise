import { deadLetterDetail } from '../../db/conflicts'
import { enqueue } from '../../db/outbox'
import type { ConflictRecord, OutboxMutation, PushableEntityType, RepriseDb } from '../../db/schema'
import { uuidv7 } from '../../lib/uuidv7'
import { leftCompleted } from '../session/writes'

/**
 * The same payload with every client-assigned id replaced by a fresh one, children included.
 *
 * Re-creating a tombstoned aggregate needs new identity for the whole of it, not just the root: a
 * routine's exercises and a session's sets carry client-assigned primary keys of their own, and the
 * server still holds those rows under the deleted parent. Re-sending them would collide.
 *
 * Only the key `id` is rewritten. `exerciseId` and friends name rows this client does not own, and
 * rewriting one would point the copy at a different exercise.
 *
 * The assumption: in every payload this client sends, a key named exactly `id` is a client-assigned
 * primary key of the aggregate or of one of its children — a routine's own id, a routine-exercise
 * id, a session's sets — and never a foreign key to something the client does not own. That holds
 * for the routine and session payloads as they are shaped today. A future payload that carried a
 * foreign key spelled plainly `id` would be rewritten wrongly here, so the rule to keep is that
 * references are named for what they point at.
 *
 * Returns new objects throughout; the conflict record it reads from is never touched.
 */
function reidentify(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(reidentify)
  if (value === null || typeof value !== 'object') return value

  const rekeyed = Object.entries(value).map(([key, nested]) =>
    key === 'id' && typeof nested === 'string' ? [key, uuidv7()] : [key, reidentify(nested)],
  )
  return Object.fromEntries(rekeyed)
}

/**
 * Apply the user's choice to a waiting conflict: keep the local copy (re-queued against the
 * server's version) or accept the server's copy (written straight into the mirror).
 *
 * A `VERSION_MISMATCH` whose `serverVersion` is null cannot be resolved either way — the server
 * refused the write without reporting the version it holds, which its own contract requires, and
 * both of that reason's answers are expressed as a version. Inventing one would write a lie into
 * the mirror or the outbox, so that case is dead-lettered instead, preserving the local copy for
 * the user to find later rather than silently discarding it.
 *
 * `DELETED` is settled before that guard is reached, because neither of its answers needs a
 * version: keeping theirs is a local delete and keeping mine asserts `baseVersion: null`. Running
 * the guard first dead-lettered a conflict the user could have settled.
 */
export async function resolveConflict(
  db: RepriseDb,
  key: [PushableEntityType, string],
  choice: 'local' | 'server',
  now: string,
  shown: { raisedAt: string; pendingClientUpdatedAt: string | null },
): Promise<void> {
  const table = db.tableFor(key[0])
  await db.transaction('rw', table, db.outbox, db.conflicts, db.deadLetters, async () => {
    const conflict = await db.conflicts.get(key)
    if (!conflict) return
    const pending = await db.outbox.get(key)
    // Stale-choice identity covers the conflict as well as the queued edit.
    if (
      conflict.raisedAt !== shown.raisedAt ||
      (pending?.clientUpdatedAt ?? null) !== shown.pendingClientUpdatedAt
    ) {
      return
    }

    if (conflict.reason === 'DELETED') {
      await db.outbox.delete(key)
      await resolveAgainstATombstone(
        db,
        {
          ...conflict,
          operation: pending?.operation ?? conflict.operation,
          localPayload: pending ? pending.payload ?? null : conflict.localPayload,
        },
        choice,
        now,
        pending?.queuedAt ?? now,
      )
      await db.conflicts.delete(key)
      return
    }

    if (conflict.serverVersion === null) {
      await db.outbox.delete(key)
      await db.deadLetters.add({
        entityType: conflict.entityType,
        entityId: conflict.entityId,
        reason: conflict.reason,
        detail: deadLetterDetail(
          'The server refused this change without reporting the version it holds, so neither copy could be chosen.',
          pending ? pending.payload ?? null : conflict.localPayload,
        ),
        raisedAt: now,
      })
      await db.conflicts.delete(key)
      return
    }

    if (conflict.reason === 'REOPEN_WINDOW_CLOSED') {
      if (choice === 'local') {
        await keepLeftCompleted(db, conflict, key, conflict.serverVersion, now)
      } else {
        await acceptServerReopenClosed(db, conflict, key, conflict.serverVersion, now)
      }
      return
    }

    if (choice === 'server') {
      await db.outbox.delete(key)
      await table.put({
        id: conflict.entityId,
        version: conflict.serverVersion,
        updatedAt: now,
        deletedAt: null,
        clientUpdatedAt: null,
        data: (conflict.serverPayload ?? {}) as Record<string, unknown>,
      })
    } else {
      // Remove before enqueue: ordinary local merging intentionally preserves the old baseVersion.
      await db.outbox.delete(key)
      await enqueue(db, pending
        ? { ...pending, baseVersion: conflict.serverVersion }
        : {
            entityType: conflict.entityType,
            entityId: conflict.entityId,
            operation: conflict.operation,
            baseVersion: conflict.serverVersion,
            clientUpdatedAt: now,
            queuedAt: now,
            ...(conflict.operation === 'UPSERT' ? { payload: conflict.localPayload } : {}),
          })
      // With nothing queued, a pull may have put the server copy in the mirror: show what is kept,
      // over the server's fields (a payload may be partial), at the version it is sent against.
      if (!pending) {
        if (conflict.operation === 'DELETE') {
          await table.delete(conflict.entityId)
        } else if (conflict.localPayload != null) {
          await table.put({
            id: conflict.entityId,
            version: conflict.serverVersion,
            updatedAt: now,
            deletedAt: null,
            clientUpdatedAt: now,
            data: { ...(conflict.serverPayload ?? {}), ...conflict.localPayload },
          })
        }
      }
    }
    await db.conflicts.delete(key)
  })
}


/**
 * The row is tombstoned server-side, and that changes what both answers mean.
 *
 * `refusalForOwnedWrite` refuses every write against a tombstone — an UPSERT and a DELETE alike,
 * at any `baseVersion` — so re-queuing under the same id is not a resolution at all: it conflicts
 * again on the next push, forever, and a stuck conflict hides every later one because the banner
 * shows the first.
 *
 * Keep theirs is therefore a local delete: accepting a deletion is what accepting it means, and
 * writing the tombstoned payload back as a live row leaves one nothing will ever remove.
 *
 * Keep mine re-creates the work under a fresh id as an ordinary create. The server will not take
 * the original id back, so the alternatives are a new row or losing the work; a new row is the
 * only one that keeps it without an API change. When there is no local payload — the user's own
 * mutation was a DELETE — there is nothing to re-create and nothing to argue about: both sides
 * agree the row is gone.
 *
 * Runs inside the caller's transaction. `enqueue` opens one over a subset of the same tables, and
 * Dexie joins a nested scope that is a subset of the outer one.
 */
async function resolveAgainstATombstone(
  db: RepriseDb,
  conflict: ConflictRecord,
  choice: 'local' | 'server',
  now: string,
  queuedAt: string,
): Promise<void> {
  const table = db.tableFor(conflict.entityType)
  await table.delete(conflict.entityId)

  if (choice === 'server' || conflict.operation === 'DELETE' || conflict.localPayload == null) return

  const freshId = uuidv7()
  const payload = reidentify(conflict.localPayload) as Record<string, unknown>

  await table.put({
    id: freshId,
    version: 0,
    updatedAt: now,
    deletedAt: null,
    clientUpdatedAt: now,
    data: payload,
  })
  await enqueue(db, {
    entityType: conflict.entityType,
    entityId: freshId,
    operation: 'UPSERT',
    // `null` asserts the row is new, which it is. A 0 would claim a server version it never had.
    baseVersion: null,
    clientUpdatedAt: now,
    queuedAt,
    payload,
  })
}

/**
 * Re-queue a settled pending DELETE at the server's version.
 *
 * A DELETE queued after the refusal represents the user's newest intent to destroy the row.
 * Rebasing its `baseVersion` prevents a stale-base conflict on the next push.
 */
async function rebasePendingDelete(
  db: RepriseDb,
  pending: OutboxMutation,
  serverVersion: number,
): Promise<void> {
  await db.outbox.put({
    ...pending,
    baseVersion: serverVersion,
    // Attempts belong to the base they were sent against (`ownEarlierPush` in db/conflicts.ts).
    sentStamps: undefined,
    sentMutationIds: undefined,
    inFlightSince: null,
  })
}

/**
 * `REOPEN_WINDOW_CLOSED`'s "keep mine". Re-sending the refused payload would be refused
 * identically, so the local changes are re-queued completed at the server's `completedAt` — and the
 * mirror is written too, because it still shows the reopened draft the server never accepted.
 * A mutation queued after the refusal is newer than the refused payload, so it is the one kept —
 * rebased to `serverVersion`, keeping its place in the FIFO.
 */
async function keepLeftCompleted(
  db: RepriseDb,
  conflict: ConflictRecord,
  key: [PushableEntityType, string],
  serverVersion: number,
  now: string,
): Promise<void> {
  const table = db.tableFor(conflict.entityType)
  await db.transaction('rw', table, db.outbox, db.conflicts, async () => {
    const pending = await db.outbox.get([...key])
    if (pending?.operation === 'DELETE') {
      await rebasePendingDelete(db, pending, serverVersion)
      await db.conflicts.delete(key)
      return
    }

    // An edit the user made after the refusal is still queued, and it is newer than the refused
    // payload — build from it. It carries the stale baseVersion the refused push did, so it is
    // deleted and re-queued at the server's version rather than merged: `enqueue`'s merge keeps
    // the pending baseVersion, which would earn the same conflict again.
    const source = pending?.payload ?? conflict.localPayload
    // Throws inside the transaction on a malformed server copy, which aborts it: nothing written.
    const draft = leftCompleted(source, conflict.serverPayload)
    await db.outbox.delete([...key])
    await table.put({
      id: conflict.entityId,
      version: serverVersion,
      updatedAt: now,
      deletedAt: null,
      clientUpdatedAt: now,
      data: { ...draft },
    })
    await enqueue(db, {
      entityType: conflict.entityType,
      entityId: conflict.entityId,
      operation: 'UPSERT',
      baseVersion: serverVersion,
      clientUpdatedAt: now,
      queuedAt: pending?.queuedAt ?? now,
      payload: { ...draft },
    })
    await db.conflicts.delete(key)
  })
}

/**
 * `REOPEN_WINDOW_CLOSED`'s "keep the server copy".
 *
 * A DELETE queued after the refusal is the newest intent on both choices: keep it queued,
 * rebased to `serverVersion`, without writing the mirror. Otherwise, discard any queued
 * reopen UPSERT so the next push cannot re-send the refused reopen, write the server copy
 * to the mirror, and clear the conflict.
 */
async function acceptServerReopenClosed(
  db: RepriseDb,
  conflict: ConflictRecord,
  key: [PushableEntityType, string],
  serverVersion: number,
  now: string,
): Promise<void> {
  const table = db.tableFor(conflict.entityType)
  await db.transaction('rw', table, db.outbox, db.conflicts, async () => {
    const pending = await db.outbox.get([...key])
    if (pending?.operation === 'DELETE') {
      await rebasePendingDelete(db, pending, serverVersion)
    } else {
      await db.outbox.delete([...key])
      await table.put({
        id: conflict.entityId,
        version: serverVersion,
        updatedAt: now,
        deletedAt: null,
        clientUpdatedAt: null,
        data: (conflict.serverPayload ?? {}) as Record<string, unknown>,
      })
    }
    await db.conflicts.delete(key)
  })
}


