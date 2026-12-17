package com.reprise.core.sync

/**
 * Folds a new local write into whatever is already queued for that entity. Port of `mergeMutation`
 * in `web/src/db/outbox.ts`; the shared cases are `contract/outbox-merge.json`.
 *
 * Every stored result carries `inFlightSince = null`: this is a user write, so whatever it replaces
 * is no longer the record a push in progress is carrying.
 */
fun mergeMutation(
    pending: OutboxMutation?,
    incoming: OutboxMutation,
): MergeResult {
    if (pending == null) {
        return MergeResult.Store(
            incoming.copy(
                inFlightSince = null,
                sentStamps = null,
                sentMutationIds = null,
                waitingOn = null,
                waitingSince = null,
            ),
        )
    }
    // A row created offline and deleted before it synced never reached the server, unless its create
    // is on the wire right now; then the DELETE is queued (and dead-lettered) rather than lost.
    if (incoming.operation == SyncOperation.DELETE && pending.baseVersion == null && pending.inFlightSince == null) {
        return MergeResult.Drop
    }
    // The original baseVersion (a version the client invented would turn a conflict into an
    // overwrite) and the original queuedAt (the FIFO order the push contract relies on) survive.
    return MergeResult.Store(
        incoming.copy(
            baseVersion = pending.baseVersion,
            queuedAt = pending.queuedAt,
            inFlightSince = null,
            sentStamps = pending.sentStamps,
            sentMutationIds = pending.sentMutationIds,
            mutationId = pending.mutationId.takeIf { sameWrite(pending, incoming) },
            waitingOn = null,
            waitingSince = null,
        ),
    )
}

private fun sameWrite(
    pending: OutboxMutation,
    incoming: OutboxMutation,
): Boolean =
    pending.operation == incoming.operation && pending.clientUpdatedAt == incoming.clientUpdatedAt &&
        (incoming.operation == SyncOperation.DELETE || pending.payload == incoming.payload)
