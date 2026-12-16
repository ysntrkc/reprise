package com.reprise.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * One mirrored aggregate (plan P1): `data` is the detail body that type's own `GET /{id}` returns,
 * stored whole as JSON text, the same document shape as the PWA's Dexie rows.
 */
@Entity(
    tableName = "mirror",
    primaryKeys = ["entity_type", "id"],
    indices = [Index("entity_type", "updated_at")],
)
data class MirrorEntity(
    @ColumnInfo(name = "entity_type") val entityType: String,
    val id: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: String?,
    val data: String,
)

/** At most one pending mutation per entity, by construction (the compound key). */
@Entity(
    tableName = "outbox",
    primaryKeys = ["entity_type", "entity_id"],
    indices = [Index("queued_at")],
)
data class OutboxEntity(
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val operation: String,
    @ColumnInfo(name = "base_version") val baseVersion: Int?,
    @ColumnInfo(name = "client_updated_at") val clientUpdatedAt: String,
    val payload: String?,
    @ColumnInfo(name = "queued_at") val queuedAt: String,
    @ColumnInfo(name = "in_flight_since") val inFlightSince: String?,
    @ColumnInfo(name = "sent_stamps") val sentStamps: String?,
    @ColumnInfo(name = "waiting_on") val waitingOn: String?,
    @ColumnInfo(name = "waiting_since") val waitingSince: String?,
    @ColumnInfo(name = "mutation_id") val mutationId: String?,
    @ColumnInfo(name = "sent_mutation_ids") val sentMutationIds: String?,
)

/** A disagreement waiting for the user: both copies, and the moment it was raised. */
@Entity(
    tableName = "conflicts",
    primaryKeys = ["entity_type", "entity_id"],
    indices = [Index("raised_at")],
)
data class ConflictEntity(
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val reason: String,
    /** The refused operation: keeping your copy of a delete must re-queue a DELETE, not an UPSERT. */
    val operation: String,
    @ColumnInfo(name = "server_version") val serverVersion: Int?,
    @ColumnInfo(name = "server_payload") val serverPayload: String?,
    @ColumnInfo(name = "local_payload") val localPayload: String?,
    @ColumnInfo(name = "raised_at") val raisedAt: String,
)

/** A change that can never reach the server; kept visible, never dropped silently. */
@Entity(tableName = "dead_letters", indices = [Index("raised_at")])
data class DeadLetterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `UNKNOWN` is for a pulled change whose shape matched no known type. */
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val reason: String,
    val detail: String,
    @ColumnInfo(name = "raised_at") val raisedAt: String,
)

@Entity(tableName = "meta")
data class MetaEntity(
    @PrimaryKey val key: String,
    val cursor: String? = null,
    @ColumnInfo(name = "last_pulled_at") val lastPulledAt: String? = null,
    /** A whole pull reached the end; `last_pulled_at` also advances on partial walks. */
    @ColumnInfo(name = "last_completed_pull_at") val lastCompletedPullAt: String? = null,
    /** `serverTime - now`, used to display dates honestly, never to rewrite a sent stamp. */
    @ColumnInfo(name = "server_time_offset_ms") val serverTimeOffsetMs: Long = 0,
    /** Minted once per device; the push envelope requires one. */
    @ColumnInfo(name = "client_id") val clientId: String? = null,
    @ColumnInfo(name = "last_sync_failed_at") val lastSyncFailedAt: String? = null,
    @ColumnInfo(name = "last_sync_error") val lastSyncError: String? = null,
    /** The entity types the stored cursor was advanced under, comma separated. */
    @ColumnInfo(name = "synced_types") val syncedTypes: String? = null,
    @ColumnInfo(name = "last_user_id") val lastUserId: String? = null,
    /** The signed-in account, as the last sign-in returned it; wiped with everything else. */
    @ColumnInfo(name = "user_email") val userEmail: String? = null,
    @ColumnInfo(name = "user_display_name") val userDisplayName: String? = null,
)

private val strings = ListSerializer(String.serializer())

fun OutboxMutation.toEntity() =
    OutboxEntity(
        entityType = entityType,
        entityId = entityId,
        operation = operation.name,
        baseVersion = baseVersion,
        clientUpdatedAt = clientUpdatedAt,
        payload = payload?.let { Json.encodeToString(JsonElement.serializer(), it) },
        queuedAt = queuedAt,
        inFlightSince = inFlightSince,
        sentStamps = sentStamps?.let { Json.encodeToString(strings, it) },
        waitingOn = waitingOn,
        waitingSince = waitingSince,
        mutationId = mutationId,
        sentMutationIds = sentMutationIds?.let { Json.encodeToString(strings, it) },
    )

fun OutboxEntity.toMutation() =
    OutboxMutation(
        entityType = entityType,
        entityId = entityId,
        operation = SyncOperation.valueOf(operation),
        baseVersion = baseVersion,
        clientUpdatedAt = clientUpdatedAt,
        payload = payload?.let { Json.parseToJsonElement(it) },
        queuedAt = queuedAt,
        inFlightSince = inFlightSince,
        sentStamps = sentStamps?.let { Json.decodeFromString(strings, it) },
        waitingOn = waitingOn,
        waitingSince = waitingSince,
        mutationId = mutationId,
        sentMutationIds = sentMutationIds?.let { Json.decodeFromString(strings, it) },
    )

/** One device-only setting, as text: the PWA's `localStorage` values. Wiped with every table on sign-out. */
@Entity(tableName = "prefs")
data class PrefEntity(
    @PrimaryKey val key: String,
    val value: String,
)
