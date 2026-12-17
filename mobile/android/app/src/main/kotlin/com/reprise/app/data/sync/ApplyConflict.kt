package com.reprise.app.data.sync

import androidx.room.withTransaction
import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.toEntity
import com.reprise.app.data.db.toMutation
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.PushConflict
import com.reprise.core.sync.Routing
import com.reprise.core.sync.ownEarlierPush
import com.reprise.core.sync.routeConflict
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** What [applyConflict] did. Beyond the routings: the refusal is about a record no longer queued
 * (`SUPERSEDED`), or the server copy is this device's own earlier push (`REBASED`, `ALREADY_APPLIED`). */
enum class ConflictOutcome { ASK_USER, DROP, DEAD_LETTER, RETRY, SUPERSEDED, REBASED, ALREADY_APPLIED }

/** The one sentence shape every dead letter says: the cause, that the change is only on this device, and the copy. */
fun deadLetterDetail(
    cause: String,
    localPayload: JsonElement?,
): String {
    val copy = if (localPayload == null || localPayload is JsonNull) "" else " Your copy: $localPayload"
    return "$cause It was not saved to the server and exists only on this device.$copy"
}

/**
 * Record what the server did with one refused mutation. Port of `applyConflict` in
 * `web/src/db/conflicts.ts`. Every branch requires the queued record to still carry this push's
 * [inFlightSince] token: a save made while the request was on the wire is a newer edit, and must not
 * be deleted, dead-lettered or offered back to the user as a conflict.
 */
suspend fun applyConflict(
    db: RepriseDatabase,
    conflict: PushConflict,
    mutation: OutboxMutation,
    now: String,
    inFlightSince: String,
): ConflictOutcome {
    val routing = routeConflict(conflict.reason, mutation.operation)
    val type = mutation.entityType
    val id = mutation.entityId
    return db.withTransaction {
        val queued = db.outbox().get(type, id)?.toMutation()
        if (queued == null || queued.inFlightSince != inFlightSince) return@withTransaction ConflictOutcome.SUPERSEDED

        if (routing == Routing.RETRY) {
            val waiting = conflict.reason == "UNRESOLVED_REFERENCE"
            val retry =
                queued.copy(
                    inFlightSince = null,
                    waitingOn = if (waiting) "UNRESOLVED_REFERENCE" else queued.waitingOn,
                    waitingSince = if (waiting) now else queued.waitingSince,
                )
            db.outbox().put(retry.toEntity())
            return@withTransaction ConflictOutcome.RETRY
        }

        // Everything below stops the mutation being pushed again.
        val own = ownEarlierPush(conflict, queued)
        if (own?.isThisRecord == true) {
            db.outbox().delete(type, id)
            return@withTransaction ConflictOutcome.ALREADY_APPLIED
        }
        if (own != null) {
            // The stamps are spent with the base they belonged to.
            db.outbox().put(
                queued
                    .copy(
                        baseVersion = own.serverVersion,
                        sentStamps = null,
                        sentMutationIds = null,
                        inFlightSince = null,
                    ).toEntity(),
            )
            return@withTransaction ConflictOutcome.REBASED
        }

        db.outbox().delete(type, id)
        when (routing) {
            Routing.ASK_USER -> {
                val serverPayload = conflict.serverPayload?.takeIf { it !is JsonNull }
                db.conflicts().put(
                    ConflictEntity(
                        entityType = type,
                        entityId = id,
                        reason = conflict.reason,
                        operation = mutation.operation.name,
                        serverVersion = conflict.serverVersion,
                        serverPayload = serverPayload?.toString(),
                        localPayload = mutation.payload?.toString(),
                        raisedAt = now,
                    ),
                )
                ConflictOutcome.ASK_USER
            }

            Routing.DEAD_LETTER -> {
                db.deadLetters().insert(
                    DeadLetterEntity(
                        entityType = type,
                        entityId = id,
                        reason = conflict.reason,
                        detail = deadLetterDetail("The server permanently refused this change.", mutation.payload),
                        raisedAt = now,
                    ),
                )
                ConflictOutcome.DEAD_LETTER
            }

            Routing.DROP, Routing.RETRY -> {
                ConflictOutcome.DROP
            }
        }
    }
}
