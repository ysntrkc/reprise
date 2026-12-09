package com.reprise.app.routine

import androidx.room.withTransaction
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.sync.versionOf
import com.reprise.app.session.data.uuidV7
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.duplicateRoutine
import com.reprise.core.routine.parseRoutine
import com.reprise.core.routine.planRoutineUpdate
import com.reprise.core.routine.routineFromSession
import com.reprise.core.routine.stripJava
import com.reprise.core.routine.toPayload
import com.reprise.core.routine.withOrderIndex
import com.reprise.core.session.Session
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

private const val TYPE = "ROUTINE"

internal class MissingLocalRoutineException(
    id: String,
) : IllegalStateException("No local routine $id")

/** Offline aggregate writes: sanitize first, commit mirror and outbox together, then request sync. */
class RoutineWrites(
    private val db: RepriseDatabase,
    private val outbox: OutboxRepository,
    private val syncNow: () -> Unit,
    private val mintId: () -> String = ::uuidV7,
) {
    suspend fun create(
        draft: RoutineDraft,
        now: Instant,
        clearDraftId: String? = null,
    ): String = mintId().also { write(it, draft, null, now, clearDraftId) }

    /** Assert the version the editor was filled from, even if a pull has since changed the row. */
    suspend fun update(
        id: String,
        draft: RoutineDraft,
        now: Instant,
        basedOnVersion: Int,
        clearDraftId: String? = null,
    ) {
        write(id, draft, basedOnVersion, now, clearDraftId)
    }

    suspend fun delete(
        id: String,
        now: Instant,
        clearDraftId: String? = null,
    ) {
        val stamp = now.toString()
        val deleted =
            db.withTransaction {
                val row = db.mirror().get(TYPE, id)
                if (row != null) {
                    db.mirror().delete(TYPE, id)
                    outbox.enqueue(
                        OutboxMutation(
                            entityType = TYPE,
                            entityId = id,
                            operation = SyncOperation.DELETE,
                            baseVersion = versionOf(Json.parseToJsonElement(row.data).jsonObject),
                            clientUpdatedAt = stamp,
                            queuedAt = stamp,
                        ),
                    )
                }
                if (clearDraftId != null) RoutineDraftStore(db.prefs()).clear(clearDraftId)
                row != null
            }
        if (deleted) syncNow()
    }

    suspend fun duplicate(
        sourceId: String,
        now: Instant,
    ): String = create(duplicateRoutine(parseRoutine(stored(sourceId)), mintId), now)

    suspend fun saveFromSession(
        session: Session,
        name: String,
        now: Instant,
    ): String = create(routineFromSession(session, stripJava(name), mintId), now)

    /** [baseline] and [basedOnVersion] are the pair shown in the update sheet. */
    suspend fun updateFromSession(
        id: String,
        baseline: RoutineDraft,
        session: Session,
        now: Instant,
        basedOnVersion: Int,
    ) {
        val plan = planRoutineUpdate(baseline, session, mintId)
        write(id, plan.draft, basedOnVersion, now, clearDraftId = id)
    }

    private suspend fun stored(id: String): JsonObject {
        val row = db.mirror().get(TYPE, id)?.takeIf { it.deletedAt == null } ?: throw MissingLocalRoutineException(id)
        return Json.parseToJsonElement(row.data).jsonObject
    }

    private suspend fun write(
        id: String,
        draft: RoutineDraft,
        basedOnVersion: Int?,
        now: Instant,
        clearDraftId: String? = null,
    ) {
        val payload = JsonObject(toPayload(withOrderIndex(draft)) + ("id" to JsonPrimitive(id)))
        val stamp = now.toString()
        db.withTransaction {
            // Check liveness alongside the write so a pull cannot leave a resurrected tombstone.
            if (basedOnVersion != null) stored(id)
            val data = JsonObject(payload + ("version" to JsonPrimitive(basedOnVersion ?: 0)))
            db.mirror().upsert(listOf(MirrorEntity(TYPE, id, stamp, null, data.toString())))
            outbox.enqueue(
                OutboxMutation(
                    entityType = TYPE,
                    entityId = id,
                    operation = SyncOperation.UPSERT,
                    baseVersion = basedOnVersion,
                    clientUpdatedAt = stamp,
                    payload = payload,
                    queuedAt = stamp,
                ),
            )
            if (clearDraftId != null) RoutineDraftStore(db.prefs()).clear(clearDraftId)
        }
        syncNow()
    }
}
