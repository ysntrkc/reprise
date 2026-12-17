package com.reprise.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
enum class SyncOperation { UPSERT, DELETE }

/** One queued local write, the same shape as the PWA's `OutboxMutation` (`web/src/db/schema.ts`). */
@Serializable
data class OutboxMutation(
    val entityType: String,
    val entityId: String,
    val operation: SyncOperation,
    /** What the client last saw the server at. `null` asserts the row is new. */
    val baseVersion: Int? = null,
    val clientUpdatedAt: String,
    val payload: JsonElement? = null,
    val queuedAt: String,
    /** Token of the push carrying this record; cleared by any user write that replaces it. */
    val inFlightSince: String? = null,
    /** Legacy timestamp history for retries that were sent without an id. */
    val sentStamps: List<String>? = null,
    val waitingOn: String? = null,
    val waitingSince: String? = null,
    /** UUIDv7 of this payload; absent on legacy rows. */
    val mutationId: String? = null,
    /** Ids sent against this base, retained across merges and cleared on rebase. */
    val sentMutationIds: List<String>? = null,
)

sealed interface MergeResult {
    data class Store(
        val mutation: OutboxMutation,
    ) : MergeResult

    data object Drop : MergeResult
}
