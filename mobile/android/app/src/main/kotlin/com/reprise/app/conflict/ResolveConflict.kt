package com.reprise.app.conflict

import androidx.room.withTransaction
import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.toEntity
import com.reprise.app.data.db.toMutation
import com.reprise.app.data.sync.deadLetterDetail
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.Validation
import com.reprise.core.session.encodeSession
import com.reprise.core.session.parseMirroredSession
import com.reprise.core.session.validateSession
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What the sheet showed when the user chose: a choice made against anything older is ignored. */
data class Shown(
    val raisedAt: String,
    val pendingClientUpdatedAt: String?,
)

/**
 * Apply the user's choice to a waiting conflict. Port of `web/src/features/sync/resolve.ts`; its
 * comments carry the reasoning, summarised at each branch here. Everything runs in one transaction,
 * so a failure (a server copy with no completion time) writes nothing.
 */
suspend fun resolveConflict(
    db: RepriseDatabase,
    entityType: String,
    entityId: String,
    keepMine: Boolean,
    now: String,
    shown: Shown,
) = db.withTransaction {
    val conflict = db.conflicts().get(entityType, entityId) ?: return@withTransaction
    val pending = db.outbox().get(entityType, entityId)?.toMutation()
    // Stale-choice identity covers the conflict as well as the queued edit.
    if (conflict.raisedAt != shown.raisedAt || pending?.clientUpdatedAt != shown.pendingClientUpdatedAt) {
        return@withTransaction
    }
    val local = pending?.payload ?: conflict.localPayload?.let(Json::parseToJsonElement)
    val serverVersion = conflict.serverVersion

    // Settled before the version guard: neither answer to a deletion needs a version.
    if (conflict.reason == "DELETED") {
        db.outbox().delete(entityType, entityId)
        val operation = pending?.operation ?: SyncOperation.valueOf(conflict.operation)
        againstATombstone(db, conflict, operation, local, keepMine, now, pending?.queuedAt ?: now)
    } else if (serverVersion == null) {
        // Both answers are a version; inventing one would write a lie. Kept where the user can find it.
        db.outbox().delete(entityType, entityId)
        db.deadLetters().insert(
            DeadLetterEntity(
                entityType = entityType,
                entityId = entityId,
                reason = conflict.reason,
                detail =
                    deadLetterDetail(
                        "The server refused this change without reporting the version it holds, " +
                            "so neither copy could be chosen.",
                        local,
                    ),
                raisedAt = now,
            ),
        )
    } else if (conflict.reason == "REOPEN_WINDOW_CLOSED") {
        reopenClosed(db, conflict, pending, serverVersion, keepMine, now)
    } else if (keepMine) {
        // Removed before enqueue: an ordinary merge keeps the old baseVersion.
        db.outbox().delete(entityType, entityId)
        OutboxRepository(db).enqueue(
            pending?.copy(baseVersion = serverVersion)
                ?: OutboxMutation(
                    entityType = entityType,
                    entityId = entityId,
                    operation = SyncOperation.valueOf(conflict.operation),
                    baseVersion = serverVersion,
                    clientUpdatedAt = now,
                    payload = local.takeIf { conflict.operation == SyncOperation.UPSERT.name },
                    queuedAt = now,
                ),
        )
        // With nothing queued, a pull may have put the server copy in the mirror; show what is kept.
        if (pending == null) showKept(db, conflict, local, serverVersion, now)
    } else {
        db.outbox().delete(entityType, entityId)
        putServerCopy(db, conflict, serverVersion, now)
    }
    db.conflicts().delete(entityType, entityId)
}

/** The kept local copy over the server's fields (a payload may be partial), at the version it is sent against. */
private suspend fun showKept(
    db: RepriseDatabase,
    conflict: ConflictEntity,
    local: JsonElement?,
    serverVersion: Int,
    now: String,
) {
    if (conflict.operation ==
        SyncOperation.DELETE.name
    ) {
        return db.mirror().delete(conflict.entityType, conflict.entityId)
    }
    val mine = local as? JsonObject ?: return
    val server = conflict.serverPayload?.let(Json::parseToJsonElement) as? JsonObject ?: JsonObject(emptyMap())
    val data = JsonObject(server + mine + ("version" to JsonPrimitive(serverVersion)))
    db.mirror().upsert(listOf(MirrorEntity(conflict.entityType, conflict.entityId, now, null, data.toString())))
}

/** The server copy as the mirror holds a pulled row: its version inside the document. */
private suspend fun putServerCopy(
    db: RepriseDatabase,
    conflict: ConflictEntity,
    serverVersion: Int,
    now: String,
) {
    val server = conflict.serverPayload?.let(Json::parseToJsonElement) as? JsonObject ?: JsonObject(emptyMap())
    val updatedAt = (server["updatedAt"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: now
    db.mirror().upsert(
        listOf(
            MirrorEntity(
                conflict.entityType,
                conflict.entityId,
                updatedAt,
                null,
                JsonObject(server + ("version" to JsonPrimitive(serverVersion))).toString(),
            ),
        ),
    )
}

/**
 * The server refuses every write against a tombstone, so neither answer re-queues under the old id.
 * Keep theirs is a local delete. Keep mine re-creates the work as a new row under fresh ids, children
 * included; a refused DELETE has nothing to re-create.
 */
private suspend fun againstATombstone(
    db: RepriseDatabase,
    conflict: ConflictEntity,
    operation: SyncOperation,
    local: JsonElement?,
    keepMine: Boolean,
    now: String,
    queuedAt: String,
) {
    db.mirror().delete(conflict.entityType, conflict.entityId)
    if (!keepMine || operation == SyncOperation.DELETE || local == null || local is JsonNull) return

    val freshId = newId()
    // The document's own id is the row's new key; reidentify alone would give it a second, different one.
    val payload =
        reidentify(local).let {
            if (it is JsonObject &&
                "id" in it
            ) {
                JsonObject(it + ("id" to JsonPrimitive(freshId)))
            } else {
                it
            }
        }
    db.mirror().upsert(listOf(MirrorEntity(conflict.entityType, freshId, now, null, payload.toString())))
    OutboxRepository(db).enqueue(
        OutboxMutation(
            entityType = conflict.entityType,
            entityId = freshId,
            operation = SyncOperation.UPSERT,
            // Null asserts the row is new; a 0 would claim a server version it never had.
            baseVersion = null,
            clientUpdatedAt = now,
            payload = payload,
            queuedAt = queuedAt,
        ),
    )
}

/**
 * `REOPEN_WINDOW_CLOSED`. A DELETE queued after the refusal is the newest intent on both answers and
 * stays, rebased. Otherwise keep mine re-queues the changes completed at the server's `completedAt`
 * (re-sending the reopen would be refused again), and keep theirs drops any queued reopen.
 */
private suspend fun reopenClosed(
    db: RepriseDatabase,
    conflict: ConflictEntity,
    pending: OutboxMutation?,
    serverVersion: Int,
    keepMine: Boolean,
    now: String,
) {
    val type = conflict.entityType
    val id = conflict.entityId
    if (pending?.operation == SyncOperation.DELETE) {
        // The stamps belong to the base they were sent against.
        db.outbox().put(
            pending
                .copy(
                    baseVersion = serverVersion,
                    sentStamps = null,
                    sentMutationIds = null,
                    inFlightSince = null,
                ).toEntity(),
        )
        return
    }
    if (!keepMine) {
        db.outbox().delete(type, id)
        putServerCopy(db, conflict, serverVersion, now)
        return
    }
    val source = pending?.payload ?: conflict.localPayload?.let(Json::parseToJsonElement)
    val draft = leftCompleted(source, conflict.serverPayload?.let(Json::parseToJsonElement))
    db.outbox().delete(type, id)
    db.mirror().upsert(
        listOf(
            MirrorEntity(
                type,
                id,
                now,
                null,
                JsonObject(draft + ("version" to JsonPrimitive(serverVersion))).toString(),
            ),
        ),
    )
    OutboxRepository(db).enqueue(
        OutboxMutation(
            entityType = type,
            entityId = id,
            operation = SyncOperation.UPSERT,
            baseVersion = serverVersion,
            clientUpdatedAt = now,
            payload = draft,
            queuedAt = pending?.queuedAt ?: now,
        ),
    )
}

/**
 * The local session, completed at the server's completion time. Port of `leftCompleted` in
 * `web/src/features/session/writes.ts`: the local copy is parsed, and the result validated before
 * anything is queued, since a draft the push refuses `MALFORMED` is never sent.
 */
internal fun leftCompleted(
    local: JsonElement?,
    server: JsonElement?,
): JsonObject {
    val session =
        (local as? JsonObject)?.let(::parseMirroredSession)
            ?: throw IllegalStateException("The local copy is not a session")
    val completedAt = ((server as? JsonObject)?.get("completedAt") as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (completedAt == null) throw IllegalStateException("The server copy carries no completion time")
    val draft = session.copy(status = SessionStatus.COMPLETED, completedAt = completedAt, reopenedAt = null)
    (validateSession(draft) as? Validation.Invalid)?.let { throw IllegalStateException(it.message) }
    // The web spells the cleared stamp out; the server reads it as cleared either way.
    return JsonObject(encodeSession(draft) + ("reopenedAt" to JsonNull))
}

@OptIn(ExperimentalUuidApi::class)
private fun newId(): String = Uuid.generateV7().toString()

/**
 * Every key named exactly `id` gets a fresh UUIDv7: the aggregate's own and its children's, which are
 * client-assigned primary keys the server still holds under the deleted parent. References such as
 * `exerciseId` name rows this client does not own and are left alone.
 */
internal fun reidentify(value: JsonElement): JsonElement =
    when (value) {
        is JsonArray -> {
            JsonArray(value.map(::reidentify))
        }

        is JsonObject -> {
            JsonObject(
                value.mapValues { (key, nested) ->
                    if (key == "id" && nested is JsonPrimitive &&
                        nested.isString
                    ) {
                        JsonPrimitive(newId())
                    } else {
                        reidentify(nested)
                    }
                },
            )
        }

        else -> {
            value
        }
    }
