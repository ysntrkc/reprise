package com.reprise.app.data.db

import androidx.room.withTransaction
import com.reprise.app.session.data.uuidV7
import com.reprise.core.sync.MergeResult
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.mergeMutation
import kotlinx.coroutines.flow.map
import java.time.Instant

/** More retries than a row plausibly sees between two acknowledgements; older stamps fall off. */
private const val SENT_STAMPS_KEPT = 8

/** The queue of local writes; port of `enqueue` and `takeBatch` in `web/src/db/outbox.ts`. */
class OutboxRepository(
    private val db: RepriseDatabase,
) {
    suspend fun pendingFor(
        entityType: String,
        entityId: String,
    ): OutboxMutation? = db.outbox().get(entityType, entityId)?.toMutation()

    fun observePending(
        entityType: String,
        entityId: String,
    ) = db.outbox().observe(entityType, entityId).map { it != null }

    /**
     * Merge and store in one transaction, together with the local row removal a dropped pair implies.
     * Two transactions would let a reload land between them and see a queue and a mirror that disagree.
     */
    suspend fun enqueue(incoming: OutboxMutation): MergeResult =
        db.withTransaction {
            val pending = pendingFor(incoming.entityType, incoming.entityId)
            when (val result = mergeMutation(pending, incoming)) {
                MergeResult.Drop -> {
                    db.outbox().delete(incoming.entityType, incoming.entityId)
                    db.mirror().delete(incoming.entityType, incoming.entityId)
                    result
                }

                is MergeResult.Store -> {
                    val mutation = result.mutation.copy(mutationId = result.mutation.mutationId ?: uuidV7())
                    db.outbox().put(mutation.toEntity())
                    MergeResult.Store(mutation)
                }
            }
        }

    /**
     * Non-waiting rows first, then waiting rows, each oldest first by instant. Equal and malformed
     * stamps retain DAO order, with malformed stamps last within each group.
     * Reading and stamping happen in one transaction, so no user write can slip between them and be
     * marked in flight without being sent.
     * The stamp is the push's own `now`, passed in: library code here never reads the clock.
     */
    suspend fun takeBatch(
        limit: Int,
        inFlightSince: String,
    ): List<OutboxMutation> =
        db.withTransaction {
            val ordered =
                db
                    .outbox()
                    .allOrdered()
                    .map { it.toMutation() to runCatching { Instant.parse(it.queuedAt) }.getOrNull() }
                    .sortedWith(compareBy(nullsLast<Instant>()) { it.second })
                    .map { it.first }
            val queued = (ordered.filter { it.waitingOn == null } + ordered.filter { it.waitingOn != null }).take(limit)
            val stamped = queued.map { markSent(it, inFlightSince) }
            db.outbox().putAll(stamped.map { it.toEntity() })
            stamped
        }

    private fun markSent(
        mutation: OutboxMutation,
        inFlightSince: String,
    ): OutboxMutation {
        // Keep a retry already sent without an id recognisable across an app upgrade.
        val legacyRetry = mutation.clientUpdatedAt in mutation.sentStamps.orEmpty()
        val id = mutation.mutationId ?: if (legacyRetry) null else uuidV7()
        val ids = mutation.sentMutationIds.orEmpty()
        return mutation.copy(
            inFlightSince = inFlightSince,
            mutationId = id,
            sentStamps = withStamp(mutation.sentStamps, mutation.clientUpdatedAt),
            sentMutationIds = if (id != null && id !in ids) ids + id else mutation.sentMutationIds,
        )
    }

    private fun withStamp(
        sent: List<String>?,
        stamp: String,
    ): List<String> {
        val known = sent.orEmpty()
        return if (stamp in known) known else (known + stamp).takeLast(SENT_STAMPS_KEPT)
    }
}
