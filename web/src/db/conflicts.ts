import type {
  ConflictReason,
  OutboxMutation,
  PushableEntityType,
  RepriseDb,
  SyncOperation,
} from './schema'

export type PushConflict = {
  entityType: PushableEntityType
  entityId: string
  reason: ConflictReason
  serverVersion?: number
  serverPayload?: unknown
  stampVersion?: number | null
  stampMutationId?: string | null
}

export type Routing = 'ask-user' | 'drop' | 'dead-letter' | 'retry'

/**
 * What `applyConflict` actually did. `superseded` is not a routing decision — it is the answer when
 * the queued record is no longer the one the refusal is about, so none of the routings apply.
 */
export type ConflictOutcome = Routing | 'superseded' | 'rebased' | 'already-applied'

/**
 * The one sentence shape every dead letter says to the user.
 *
 * Two places write this table for two different reasons, and before this they read as two different
 * products: one named a reason code, the other dumped a payload, and neither said the thing that
 * actually matters — that the change is now on this device and nowhere else. `cause` varies; the
 * consequence and the preserved copy do not.
 */
export function deadLetterDetail(cause: string, localPayload: unknown): string {
  const copy =
    localPayload === null || localPayload === undefined
      ? ''
      : ` Your copy: ${JSON.stringify(localPayload)}`
  return `${cause} It was not saved to the server and exists only on this device.${copy}`
}

/**
 * What the client does with each refusal, derived from what the refusal carries back
 * (`docs/reprise-api-endpoints.md:2281-2288`) rather than from a policy invented here.
 *
 * Takes the operation because one reason covers two situations that need opposite handling.
 */
export function routeConflict(reason: ConflictReason, operation: SyncOperation): Routing {
  switch (reason) {
    // The only reasons with a second copy to compare. Key Decision 2: a disagreement between two
    // writers is never resolved silently. `applyConflict` sets aside the one case that is not a
    // disagreement at all — this device meeting its own earlier push (`ownEarlierPush`).
    case 'DELETED':
      // A delete that meets a tombstone has nothing left to decide: its own first attempt was
      // applied and the answer lost, or another device deleted the row first. Gone is gone.
      return operation === 'DELETE' ? 'drop' : 'ask-user'
    case 'VERSION_MISMATCH':
    case 'REOPEN_WINDOW_CLOSED':
      return 'ask-user'
    case 'NOT_FOUND':
      // Two situations, one name (docs/reprise-api-endpoints.md:2284). A DELETE for a row that
      // never existed is inert — the user wanted it gone and it is gone. An UPSERT carrying a
      // baseVersion is an edit the user believes is saved, for a row the server has no record
      // of; dropping that silently is the same lost write that FORBIDDEN and MALFORMED are
      // dead-lettered to avoid, so it earns the same visibility.
      return operation === 'DELETE' ? 'drop' : 'dead-letter'
    // Permanent. The same bytes fail identically every time, so retrying is an infinite loop.
    case 'FORBIDDEN':
    case 'MALFORMED':
      return 'dead-letter'
    // Both remain queued; an unresolved link also carries a repairable waiting state.
    case 'APPLY_FAILED':
    case 'UNRESOLVED_REFERENCE':
      return 'retry'
  }
  // Exhaustive at compile time, not at run time: a reason newer than this bundle lands here, and
  // falling out as undefined would let applyConflict delete the queued write with no trace.
  return 'dead-letter'
}

/**
 * Record what the server did with one refused mutation.
 *
 * `inFlightSince` is the token of the push that sent it, and every branch below is conditional on
 * the queued record still carrying that token. A save made while the request was on the wire merges
 * into the row that was sent and clears the token, and that newer copy must not be deleted,
 * dead-lettered, or offered back to the user as a conflict: the payload the server refused is one
 * the user has already superseded, so restoring it from a conflict banner would destroy the newer
 * edit and leave no trace of it. Same mechanism, same reason, as `push`'s acknowledged-row deletion.
 */
/**
 * Whether a version mismatch is this device meeting its own earlier push, and if so the server
 * version that push produced.
 *
 * At-least-once delivery has a gap no client can close alone: the server applies a mutation, the
 * answer is lost, and the retry still carries the old `baseVersion`. Two facts on the server copy
 * tell that apart from a real conflict, and both are required.
 *
 * The mutation id must match one this entry sent against this base. Only legacy-only sends can
 * fall back to `clientUpdatedAt`; two devices can write at the same millisecond. Compare legacy
 * timestamps as instants, not text: the server can omit the fraction the browser always writes.
 *
 * The version must have advanced past the base, with no writes since the stamp. An unstamped
 * PATCH leaves the old stamp standing but advances the version. Without a stamp version (an old
 * server or row), require exactly one version past the base, counting a create from -1 to 0.
 *
 * Only for VERSION_MISMATCH. A tombstone is a different question whoever wrote the last live copy,
 * and the reopen window is a rule, not a race.
 */
export function ownEarlierPush(
  conflict: PushConflict,
  queued: OutboxMutation,
): { serverVersion: number; isThisRecord: boolean } | null {
  const { serverVersion, serverPayload, stampVersion, stampMutationId } = conflict
  if (conflict.reason !== 'VERSION_MISMATCH') return null
  const base = queued.baseVersion ?? -1
  if (serverVersion == null || serverVersion <= base) return null
  if (serverVersion !== (stampVersion ?? base + 1)) return null
  if (stampMutationId != null) {
    return queued.sentMutationIds?.includes(stampMutationId)
      ? { serverVersion, isThisRecord: queued.mutationId === stampMutationId }
      : null
  }
  if (queued.sentMutationIds?.length) return null
  if (typeof serverPayload !== 'object' || serverPayload === null) return null
  const stamp = (serverPayload as Record<string, unknown>).clientUpdatedAt
  if (typeof stamp !== 'string') return null
  const serverInstant = Date.parse(stamp)
  if (Number.isNaN(serverInstant)) return null
  if (!(queued.sentStamps ?? []).some((sent) => Date.parse(sent) === serverInstant)) return null
  return { serverVersion, isThisRecord: Date.parse(queued.clientUpdatedAt) === serverInstant }
}

export async function applyConflict(
  db: RepriseDb,
  conflict: PushConflict,
  mutation: OutboxMutation,
  now: string,
  inFlightSince: string,
): Promise<ConflictOutcome> {
  const routing = routeConflict(conflict.reason, mutation.operation)
  const key = [conflict.entityType, conflict.entityId] as const

  return db.transaction('rw', db.outbox, db.conflicts, db.deadLetters, async () => {
    // A missing row counts as superseded too: the only things that remove one are this function and
    // a merge that dropped a create the user undid, and neither leaves a mutation this refusal is
    // still about.
    const queued = await db.outbox.get([...key])
    if (queued?.inFlightSince !== inFlightSince) return 'superseded'

    if (routing === 'retry') {
      await db.outbox.put({
        ...queued,
        inFlightSince: null,
        ...(conflict.reason === 'UNRESOLVED_REFERENCE'
          ? {
              waitingOn: 'UNRESOLVED_REFERENCE' as const,
              waitingSince: now,
            }
          : {}),
      })
      return routing
    }

    // Everything below stops the mutation being pushed again. Leaving it queued while also
    // showing the user a conflict would re-send the losing copy on the next run.
    const own = ownEarlierPush(conflict, queued)
    if (own?.isThisRecord) {
      // The server already holds exactly this record. Sending it again would write it twice.
      await db.outbox.delete([...key])
      return 'already-applied'
    }
    if (own) {
      // The server holds what this entry sent before, and the record has been edited since. The
      // newer record goes at the version the server really holds, and the user is asked nothing.
      // The attempts are spent with the base they belonged to: kept, one could match a second time
      // after a write that brought no stamp left it on the row.
      await db.outbox.put({
        ...queued,
        baseVersion: own.serverVersion,
        sentStamps: undefined,
        sentMutationIds: undefined,
        inFlightSince: null,
      })
      return 'rebased'
    }

    await db.outbox.delete([...key])

    if (routing === 'ask-user') {
      await db.conflicts.put({
        entityType: conflict.entityType,
        entityId: conflict.entityId,
        reason: conflict.reason,
        operation: mutation.operation,
        serverVersion: conflict.serverVersion ?? null,
        serverPayload: conflict.serverPayload ?? null,
        localPayload: mutation.payload ?? null,
        raisedAt: now,
      })
      return routing
    }

    if (routing === 'dead-letter') {
      // Read by `DeadLetterNotice`, which is what makes this visible rather than merely recorded:
      // the user believes their data is saved, and silence about a mutation that will never be sent
      // is the same failure as a lost write, arriving later.
      await db.deadLetters.add({
        entityType: conflict.entityType,
        entityId: conflict.entityId,
        reason: conflict.reason,
        detail: deadLetterDetail('The server permanently refused this change.', mutation.payload),
        raisedAt: now,
      })
    }

    return routing
  })
}
