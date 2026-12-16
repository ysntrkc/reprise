package com.reprise.app.data.sync

import androidx.room.withTransaction
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.core.sync.PushConflict
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Instant

/** The feed's page size default is 50 and its maximum 200; out of range is a 400, never a clamp. */
private const val PAGE_LIMIT = 200

/** A push carries at most 500 mutations. */
const val PUSH_BATCH_LIMIT = 500

/**
 * The server sent something this app is too old to read. The remedy is the user's (an update), and
 * it is never a dead letter: the row is safe on the server and arrives once the app can read it.
 */
class StaleAppException :
    Exception(
        "This version of the app is too old to read some changes from the server. " +
            "Update the app — nothing has been lost, and those changes will arrive once it is updated.",
    )

data class SyncOutcome(
    val pushed: Int,
    val pulled: Int,
    val omittedTypes: List<String>,
)

data class PullResult(
    val pages: Int,
    val applied: Int,
    val unclassified: Int,
    val omittedTypes: List<String>,
)

data class PushResult(
    val applied: Int,
    val conflicts: Int,
)

/** The user-facing reason for a failed sync, with one fallback wording. */
fun syncFailureReason(cause: Throwable): String = cause.message ?: "The last sync did not complete."

/**
 * Pushes the outbox, then pulls the feed. Port of `web/src/db/sync.ts`; its comments name the
 * traps this reproduces. [clock] is read once per run: that `now` stamps the run's writes and is the
 * push's in-flight token.
 */
class SyncEngine(
    private val db: RepriseDatabase,
    private val api: ApiClient,
    private val outbox: OutboxRepository,
    /** Runs after each successful pull, best effort: its failure is not the sync's. */
    private val afterPull: suspend () -> Unit = {},
    private val clock: () -> Instant,
) {
    // Two concurrent runs push the same rows twice and race each other on the cursor.
    private val mutex = Mutex()

    private val runningState = MutableStateFlow(false)

    /** True while a run holds the mutex: the home screen's progress bar. */
    val running: StateFlow<Boolean> = runningState

    /** Runs [block] while no sync run is in flight, and keeps one from starting until it ends. */
    suspend fun whileIdle(block: suspend () -> Unit) = mutex.withLock { block() }

    // Set by a request that meets a run in flight; the holder checks it after it lets go of the mutex.
    private val rerun = AtomicBoolean(false)
    private val rerunFull = AtomicBoolean(false)

    /**
     * Asks for a run without waiting for one: a run in flight goes again once it ends. The scheduler
     * calls it on every "Sync now", because WorkManager drops a request while its worker runs.
     */
    fun requestRun(full: Boolean = false) {
        if (full) rerunFull.set(true)
        rerun.set(true)
    }

    /**
     * One run at a time; null when another run holds the mutex. That caller's request is not lost: the
     * holder runs again, since a write queued after it took its batch would otherwise wait 15 minutes.
     */
    suspend fun run(full: Boolean = false): SyncOutcome? = runPasses(full, waitForTurn = false)

    private suspend fun runPasses(
        full: Boolean,
        waitForTurn: Boolean,
    ): SyncOutcome? {
        var outcome: SyncOutcome? = null
        var wantFull = full
        var wait = waitForTurn
        do {
            if (wait) {
                mutex.lock()
            } else if (!mutex.tryLock()) {
                requestRun(wantFull)
                return outcome
            }
            wait = false
            try {
                // Cleared after taking the mutex: whatever asked before this point is answered by this pass.
                rerun.set(false)
                wantFull = rerunFull.getAndSet(false) || wantFull
                outcome = pass(wantFull)
                wantFull = false
            } finally {
                mutex.unlock()
            }
        } while (rerun.get())
        return outcome
    }

    private suspend fun pass(full: Boolean): SyncOutcome {
        runningState.value = true
        try {
            val now = clock().toString()
            val pushed = push(now)
            // `full` reaches the pull only: queued work leaves the device before the feed is re-read.
            val pulled = pull(now, full)
            clearFailure()
            try {
                afterPull()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
            return SyncOutcome(pushed.applied, pulled.applied, pulled.omittedTypes)
        } finally {
            runningState.value = false
        }
    }

    /**
     * Pull right after a write that went straight to REST, so the screen it returns to shows it.
     * Waits for its turn behind a run that already holds the mutex, since that run may predate the
     * write. Never throws: the write already succeeded, so a failure here is recorded, not the write's.
     */
    suspend fun pullAfterWrite() {
        try {
            runPasses(full = false, waitForTurn = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { recordFailure(syncFailureReason(e), clock().toString()) }
        }
    }

    suspend fun pull(
        now: String,
        full: Boolean = false,
    ): PullResult {
        // Forced: an app that learned a type since the last walk has a cursor that stepped over its rows.
        var walkFromStart = full || readableTypesGrew()
        var cursor = if (walkFromStart) null else db.meta().get(SYNC_META_KEY)?.cursor
        var pages = 0
        var applied = 0
        var unclassified = 0
        val omitted = linkedSetOf<String>()

        while (true) {
            val query = StringBuilder("limit=$PAGE_LIMIT&types=").append(encode(READABLE_TYPES.joinToString(",")))
            if (walkFromStart) {
                query.append(
                    "&full=true",
                )
            } else {
                cursor?.let { query.append("&cursor=").append(encode(it)) }
            }
            val page = api.request("GET", "/sync/pull?$query")!!.jsonObject
            pages += 1
            (page["omittedTypes"] as? JsonArray)?.forEach { type ->
                (type as? JsonPrimitive)?.takeIf { it.isString }?.let {
                    omitted +=
                        it.content
                }
            }

            // Per page: the throw below comes before this page's cursor is written, so it is retried whole.
            var unsupported = 0
            for (change in page.list("changes")) {
                when (applyChange(db, change)) {
                    ApplyOutcome.APPLIED -> {
                        applied += 1
                    }

                    ApplyOutcome.UNSUPPORTED -> {
                        unsupported += 1
                    }

                    ApplyOutcome.UNCLASSIFIED -> {
                        unclassified += 1
                        deadLetterUnclassified(change, now)
                    }

                    ApplyOutcome.SKIPPED_STALE, ApplyOutcome.SKIPPED_PENDING -> {
                        Unit
                    }
                }
            }
            for (deletion in page.list("deletions")) {
                val tombstone = deletion as? JsonObject ?: continue
                val type = (tombstone["entityType"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val id = (tombstone["entityId"] as? JsonPrimitive)?.content ?: continue
                when {
                    // A string this app does not know is a newer protocol: stall for the update.
                    type != null && type !in READABLE_TYPES -> {
                        unsupported += 1
                    }

                    type == null -> {
                        unclassified += 1
                        deadLetterUnclassified(buildJsonObject { put("id", id) }, now)
                    }

                    // A tombstone must not remove a row whose edit is still queued: the push asks the user.
                    type != "EXERCISE" && outbox.pendingFor(type, id) != null -> {
                        Unit
                    }

                    else -> {
                        db.mirror().delete(type, id)
                    }
                }
            }

            // Before the cursor moves: stepping past these rows would lose them to this device.
            if (unsupported > 0) throw StaleAppException()

            val nextCursor = (page["nextCursor"] as? JsonPrimitive)?.content
            writeCursor(nextCursor, (page["serverTime"] as? JsonPrimitive)?.content, now)
            cursor = nextCursor
            // full=true ignores the cursor on every page, so only the first page may carry it.
            walkFromStart = false
            // hasMore is the only end-of-feed signal; nextCursor is never null.
            if ((page["hasMore"] as? JsonPrimitive)?.booleanOrNull != true) {
                patchMeta { it.copy(lastCompletedPullAt = now) }
                break
            }
        }
        return PullResult(pages, applied, unclassified, omitted.toList())
    }

    suspend fun push(now: String): PushResult {
        // `now` doubles as this push's in-flight token; the mutex keeps one push on the wire.
        val batch = outbox.takeBatch(PUSH_BATCH_LIMIT, now)
        // An empty `mutations` array is itself a 400.
        if (batch.isEmpty()) return PushResult(0, 0)

        val body =
            buildJsonObject {
                put("clientId", clientId())
                putJsonArray("mutations") {
                    batch.forEach { m ->
                        addJsonObject {
                            put("entityType", m.entityType)
                            put("operation", m.operation.name)
                            put("entityId", m.entityId)
                            put("baseVersion", m.baseVersion?.let(::JsonPrimitive) ?: JsonNull)
                            put("clientUpdatedAt", m.clientUpdatedAt)
                            m.mutationId?.let { put("mutationId", it) }
                            if (m.operation == SyncOperation.UPSERT) m.payload?.let { put("payload", it) }
                        }
                    }
                }
            }
        val response = api.request("POST", "/sync/push", body)!!.jsonObject

        // One transaction, and each row deleted only while it still carries this push's token: a save
        // made during the round trip merged into the sent row and belongs to the next push.
        val appliedIds = response.list("applied").mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
        db.withTransaction {
            for (mutation in batch) {
                if (mutation.entityId !in appliedIds) continue
                val queued = db.outbox().get(mutation.entityType, mutation.entityId)
                if (queued?.inFlightSince ==
                    mutation.inFlightSince
                ) {
                    db.outbox().delete(mutation.entityType, mutation.entityId)
                }
            }
        }

        val conflicts = response.list("conflicts").mapNotNull { it as? JsonObject }
        for (refusal in conflicts) {
            val type = (refusal["entityType"] as? JsonPrimitive)?.content
            val id = (refusal["entityId"] as? JsonPrimitive)?.content
            val mutation = batch.find { it.entityId == id && it.entityType == type } ?: continue
            val conflict =
                PushConflict(
                    reason = (refusal["reason"] as? JsonPrimitive)?.content.orEmpty(),
                    serverVersion = (refusal["serverVersion"] as? JsonPrimitive)?.intOrNull,
                    serverPayload = refusal["serverPayload"]?.takeIf { it !is JsonNull },
                    stampVersion = (refusal["stampVersion"] as? JsonPrimitive)?.intOrNull,
                    stampMutationId = (refusal["stampMutationId"] as? JsonPrimitive)?.contentOrNull,
                )
            applyConflict(db, conflict, mutation, now, now)
        }
        return PushResult(appliedIds.size, conflicts.size)
    }

    /** A failed pull with an empty outbox would otherwise show stale data with nothing to say so. */
    suspend fun recordFailure(
        reason: String,
        now: String = clock().toString(),
    ) = patchMeta { it.copy(lastSyncFailedAt = now, lastSyncError = reason) }

    /** Recorded, not retained: a stale error beside a fresh pull would mislead about freshness. */
    suspend fun clearFailure() = patchMeta { it.copy(lastSyncFailedAt = null, lastSyncError = null) }

    /** Read and write in one transaction, keeping every field the caller does not change. */
    private suspend fun patchMeta(change: (MetaEntity) -> MetaEntity) =
        db.withTransaction {
            val existing = db.meta().get(SYNC_META_KEY) ?: MetaEntity(key = SYNC_META_KEY)
            db.meta().put(change(existing))
        }

    /** The position is only meaningful with the type set it was read under, so both are written together. */
    private suspend fun writeCursor(
        cursor: String?,
        serverTime: String?,
        now: String,
    ) = patchMeta { meta ->
        val offset = runCatching { (Instant.parse(serverTime!!) - Instant.parse(now)).inWholeMilliseconds }.getOrNull()
        meta.copy(
            cursor = cursor,
            syncedTypes = READABLE_TYPES.joinToString(","),
            lastPulledAt = now,
            serverTimeOffsetMs = offset ?: meta.serverTimeOffsetMs,
        )
    }

    /** A device with no recorded set advanced its cursor before the negotiation, skipping nothing. */
    private suspend fun readableTypesGrew(): Boolean {
        val recorded =
            db
                .meta()
                .get(SYNC_META_KEY)
                ?.syncedTypes
                ?.split(",") ?: return false
        return READABLE_TYPES.any { it !in recorded }
    }

    /** A stable per-device id, minted once inside one transaction. The push envelope requires one. */
    private suspend fun clientId(): String =
        db.withTransaction {
            val existing = db.meta().get(SYNC_META_KEY)?.clientId
            existing ?: UUID.randomUUID().toString().also { minted -> patchMeta { it.copy(clientId = minted) } }
        }

    private suspend fun deadLetterUnclassified(
        payload: JsonElement,
        now: String,
    ) {
        val id = ((payload as? JsonObject)?.get("id") as? JsonPrimitive)?.content ?: "unknown"
        db.deadLetters().insert(
            DeadLetterEntity(
                entityType = "UNKNOWN",
                entityId = id,
                reason = "MALFORMED",
                detail = "A pulled change matched no known entity shape and was not mirrored.",
                raisedAt = now,
            ),
        )
    }

    private fun JsonObject.list(key: String): List<JsonElement> = (get(key) as? JsonArray) ?: emptyList()

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
