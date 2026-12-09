package com.reprise.app.session.data

import androidx.room.withTransaction
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.versionOf
import com.reprise.core.parseMillis
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.Validation
import com.reprise.core.session.encodeSession
import com.reprise.core.session.parseMirroredSession
import com.reprise.core.session.validateSession
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private const val TYPE = "WORKOUT_SESSION"

/** BR-03. Measured from the stored `completedAt`, which on this path is the client's own stamp. */
const val REOPEN_WINDOW_MS = 48 * 60 * 60 * 1000L

/** BR-03's client-side gate; the server enforces the same window on replace, judged at `reopenedAt`. */
fun canReopen(
    completedAt: String?,
    now: Instant,
): Boolean = completedAt != null && now.toEpochMilliseconds() - parseMillis(completedAt) <= REOPEN_WINDOW_MS

@OptIn(ExperimentalUuidApi::class)
internal fun uuidV7(): String = Uuid.generateV7().toString()

/**
 * Session writes. Port of `web/src/features/session/writes.ts`; its comments carry the reasoning.
 * Validation runs before the transaction: a draft the push refuses `MALFORMED` dead-letters and is
 * never sent, so it must never reach the queue. The mirror row and the outbox entry commit together;
 * the row's version lives in its document, where [versionOf] reads it.
 */
class SessionWrites(
    private val db: RepriseDatabase,
    private val outbox: OutboxRepository,
    private val syncNow: () -> Unit,
    private val mintId: () -> String = ::uuidV7,
) {
    /** `baseVersion` null asserts the row is new; a 0 would claim a server version never seen. */
    suspend fun create(
        draft: Session,
        now: Instant,
    ): String = mintId().also { write(it, draft, null, now) }

    /**
     * [baseVersion] is the one the form was filled from; re-reading it would hide a pulled change. An
     * edit queued behind a completion was built on the draft: storing it would undo the completion.
     */
    suspend fun update(
        id: String,
        draft: Session,
        now: Instant,
        baseVersion: Int,
    ) {
        // A completed session is read only until reopened.
        check(stored(id).status != SessionStatus.COMPLETED) { "The session is already completed" }
        write(id, draft, baseVersion, now)
    }

    /** `DRAFT → COMPLETED` as a field change: the outbox queues aggregates, not route calls. */
    suspend fun complete(
        id: String,
        now: Instant,
        baseVersion: Int,
        perceivedEffort: Int?,
    ) {
        val current = stored(id)
        val done =
            current.copy(
                status = SessionStatus.COMPLETED,
                completedAt = now.toString(),
                perceivedEffort = perceivedEffort ?: current.perceivedEffort,
            )
        write(id, done, baseVersion, now)
    }

    /** Refused locally after 48 h. The first unsynced reopen is kept: the server judges that one. */
    suspend fun reopen(
        id: String,
        now: Instant,
        baseVersion: Int,
    ) {
        val current = stored(id)
        check(canReopen(current.completedAt, now)) { "A session can only be reopened within 48 hours of completing it" }
        val reopened =
            current.copy(
                status = SessionStatus.DRAFT,
                completedAt = null,
                reopenedAt = current.reopenedAt ?: now.toString(),
            )
        write(id, reopened, baseVersion, now)
    }

    /**
     * An outbox `DELETE` at the row's own version; a delete asserts nothing about fields the user was
     * shown. A missing row is a no-op: the delete may already have been applied.
     */
    suspend fun delete(
        id: String,
        now: Instant,
    ) {
        val existing = db.mirror().get(TYPE, id) ?: return
        val stamp = now.toString()
        db.withTransaction {
            db.mirror().delete(TYPE, id)
            outbox.enqueue(
                OutboxMutation(
                    entityType = TYPE,
                    entityId = id,
                    operation = SyncOperation.DELETE,
                    baseVersion = versionOf(Json.parseToJsonElement(existing.data).jsonObject),
                    clientUpdatedAt = stamp,
                    queuedAt = stamp,
                ),
            )
        }
        syncNow()
    }

    /** The mirrored session; an edit to a row that is absent or unreadable is the caller's mistake. */
    private suspend fun stored(id: String): Session {
        val row = checkNotNull(db.mirror().get(TYPE, id)) { "No local session $id" }
        return checkNotNull(parseMirroredSession(Json.parseToJsonElement(row.data).jsonObject)) {
            "The local session $id is unreadable"
        }
    }

    private suspend fun write(
        id: String,
        draft: Session,
        baseVersion: Int?,
        now: Instant,
    ) {
        val refused = validateSession(draft) as? Validation.Invalid
        if (refused != null) throw IllegalArgumentException("${refused.path}: ${refused.message}")
        val payload = encodeSession(draft)
        val stamp = now.toString()
        db.withTransaction {
            val data = JsonObject(payload + ("version" to JsonPrimitive(baseVersion ?: 0)))
            db.mirror().upsert(listOf(MirrorEntity(TYPE, id, stamp, null, data.toString())))
            outbox.enqueue(
                OutboxMutation(
                    entityType = TYPE,
                    entityId = id,
                    operation = SyncOperation.UPSERT,
                    baseVersion = baseVersion,
                    clientUpdatedAt = stamp,
                    payload = payload,
                    queuedAt = stamp,
                ),
            )
        }
        syncNow()
    }
}
