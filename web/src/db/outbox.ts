import { uuidv7 } from '../lib/uuidv7'
import type { OutboxMutation, PushableEntityType, RepriseDb } from './schema'

export type MergeResult = { action: 'store'; mutation: OutboxMutation } | { action: 'drop' }

/**
 * Fold a new local write into whatever is already queued for that entity.
 *
 * Pure, and returns new objects — the pending record is never edited in place, because it is also
 * the value a concurrent reader may be holding.
 *
 * Every stored result carries `inFlightSince: null`. This is a user write, so whatever it replaces
 * is no longer the record a push in progress is carrying, and `push` must not delete it when that
 * push is acknowledged.
 */
export function mergeMutation(
  pending: OutboxMutation | undefined,
  incoming: OutboxMutation,
): MergeResult {
  if (!pending) {
    return {
      action: 'store',
      mutation: {
        ...incoming,
        inFlightSince: null,
        sentStamps: undefined,
        sentMutationIds: undefined,
        waitingOn: undefined,
        waitingSince: undefined,
      },
    }
  }

  // A row created offline and deleted before it ever synced never reached the server. Pushing its
  // DELETE would earn NOT_FOUND for a row that was never anyone's, and leave the user a permanent
  // dead-letter to puzzle over. Dropping both is the truthful outcome.
  //
  // Unless the create is on the wire right now, in which case the server may already hold the row
  // and dropping both loses the delete in silence. Queue the DELETE instead. It carries
  // `baseVersion: null`, which the server refuses as MALFORMED
  // (docs/reprise-api-endpoints.md:2286), and that dead-letters where the user can see it.
  //
  // That is a deliberate downgrade from silent data loss to a visible failure, not the final
  // answer. The correct behaviour is to send the DELETE once the create is acknowledged and its
  // applied version is known — which needs the push contract to report applied versions, not just
  // applied ids. Filed rather than done here.
  if (incoming.operation === 'DELETE' && pending.baseVersion === null && !pending.inFlightSince) {
    return { action: 'drop' }
  }

  // Everything else keeps the ORIGINAL baseVersion and the ORIGINAL queuedAt.
  //
  // baseVersion asserts what the client last saw the server at; advancing it to a version the
  // client invented turns a genuine conflict into a silent overwrite, which is the one outcome
  // Key Decision 2 forbids.
  //
  // queuedAt is this entity's place in the FIFO `takeBatch` reads, and the push contract applies
  // mutations in the order the client sent them (docs/reprise-api-endpoints.md:2250). Taking the
  // incoming stamp would send an entity to the back of the queue every time it is edited again,
  // so a routine created before the session that references it could be pushed after it — and
  // `workout_sessions.routine_id` is a real foreign key.
  return {
    action: 'store',
    mutation: {
      ...incoming,
      baseVersion: pending.baseVersion,
      queuedAt: pending.queuedAt,
      inFlightSince: null,
      // What earlier pushes carried is a fact about the entity's queue entry, not about this edit.
      sentStamps: pending.sentStamps,
      sentMutationIds: pending.sentMutationIds,
      mutationId: sameWrite(pending, incoming) ? pending.mutationId : undefined,
      waitingOn: undefined,
      waitingSince: undefined,
    },
  }
}

function sameWrite(pending: OutboxMutation, incoming: OutboxMutation): boolean {
  return pending.operation === incoming.operation && pending.clientUpdatedAt === incoming.clientUpdatedAt &&
    (incoming.operation === 'DELETE' || canonicalJson(pending.payload) === canonicalJson(incoming.payload))
}

/** JSON with object keys sorted, so two payloads differing only in key order compare equal, as on Android. */
function canonicalJson(value: unknown): string {
  return JSON.stringify(value, (_key, nested: unknown) =>
    nested !== null && typeof nested === 'object' && !Array.isArray(nested)
      ? Object.fromEntries(Object.entries(nested).sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)))
      : nested)
}

export async function pendingFor(
  db: RepriseDb,
  entityType: PushableEntityType,
  entityId: string,
): Promise<OutboxMutation | undefined> {
  return db.outbox.get([entityType, entityId])
}

/**
 * Merge and store in one transaction, together with the local row removal a dropped pair implies.
 * Two transactions would let a reload land between them and see a queue and a mirror that disagree.
 */
export async function enqueue(db: RepriseDb, incoming: OutboxMutation): Promise<MergeResult> {
  const table = db.tableFor(incoming.entityType)

  return db.transaction('rw', db.outbox, table, async () => {
    const pending = await db.outbox.get([incoming.entityType, incoming.entityId])
    const result = mergeMutation(pending, incoming)

    if (result.action === 'drop') {
      await db.outbox.delete([incoming.entityType, incoming.entityId])
      await table.delete(incoming.entityId)
      return result
    }

    const mutation = { ...result.mutation, mutationId: result.mutation.mutationId ?? uuidv7() }
    await db.outbox.put(mutation)
    return { action: 'store', mutation }
  })
}

/**
 * Non-waiting rows first, then waiting rows, each ordered oldest first.
 *
 * Reading and stamping happen in one transaction, so no user write can slip between them and be
 * marked as in flight without ever being sent. The stamp is the push's own `now`, passed in rather
 * than minted here — library code in this file never reads the clock.
 */
/** More retries than a row plausibly sees between two acknowledgements; older stamps fall off. */
const SENT_STAMPS_KEPT = 8

function withStamp(sent: string[] | undefined, stamp: string): string[] {
  const known = sent ?? []
  return known.includes(stamp) ? known : [...known, stamp].slice(-SENT_STAMPS_KEPT)
}

function markSent(mutation: OutboxMutation, inFlightSince: string): OutboxMutation {
  // Keep a retry that was already sent without an id recognisable across an app upgrade.
  const legacyRetry = mutation.sentStamps?.includes(mutation.clientUpdatedAt)
  const mutationId = mutation.mutationId ?? (legacyRetry ? undefined : uuidv7())
  const ids = mutation.sentMutationIds ?? []
  return {
    ...mutation,
    inFlightSince,
    mutationId,
    sentStamps: withStamp(mutation.sentStamps, mutation.clientUpdatedAt),
    sentMutationIds: mutationId && !ids.includes(mutationId) ? [...ids, mutationId] : mutation.sentMutationIds,
  }
}

export async function takeBatch(
  db: RepriseDb,
  limit: number,
  inFlightSince: string,
): Promise<OutboxMutation[]> {
  return db.transaction('rw', db.outbox, async () => {
    const ordered = await db.outbox.orderBy('queuedAt').toArray()
    const ready = ordered.filter((row) => row.waitingOn == null)
    const waiting = ordered.filter((row) => row.waitingOn != null)
    const queued = [...ready, ...waiting].slice(0, limit)
    const stamped = queued.map((mutation) => markSent(mutation, inFlightSince))
    await db.outbox.bulkPut(stamped)
    return stamped
  })
}
