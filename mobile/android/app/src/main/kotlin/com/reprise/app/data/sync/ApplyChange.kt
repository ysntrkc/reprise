package com.reprise.app.data.sync

import androidx.room.withTransaction
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.RepriseDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val SYNC_META_KEY = "sync"

/**
 * Every type this app can mirror, and what it tells the server it can read (`?types=`). Same order
 * as the PWA's `READABLE_TYPES`. `EXERCISE` is pull-only: the outbox never holds one.
 */
val READABLE_TYPES = listOf("WORKOUT_SESSION", "ROUTINE", "EXERCISE", "PLACE", "SYMPTOM_ENTRY", "SYMPTOM_ISSUE")

enum class ApplyOutcome { APPLIED, SKIPPED_STALE, SKIPPED_PENDING, UNCLASSIFIED, UNSUPPORTED }

/**
 * The type of an untagged change, from its shape: the fallback for a server old enough to predate
 * the `entityType` tag. Deliberately strict and never `PLACE`, as in `web/src/db/sync.ts`.
 */
fun classifyChange(payload: JsonObject): String? =
    when {
        "performedOn" in payload -> "WORKOUT_SESSION"
        "primaryMuscles" in payload || "equipment" in payload -> "EXERCISE"
        "exercises" in payload && "name" in payload -> "ROUTINE"
        else -> null
    }

private sealed interface TypeResolution {
    data class Known(
        val type: String,
    ) : TypeResolution

    /** A declared type this app does not have: a stale app, fixed by an update. Never dead-lettered. */
    data object Unsupported : TypeResolution

    /** No usable type and no shape match: the end of the road, so dead-lettered. */
    data object Unclassified : TypeResolution
}

private fun resolveType(payload: JsonObject): TypeResolution {
    val declared =
        payload["entityType"]
            ?: return classifyChange(payload)?.let(TypeResolution::Known) ?: TypeResolution.Unclassified
    // A declared type that is not even a string is a malformed response, which no update can fix.
    val text = (declared as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return TypeResolution.Unclassified
    return if (text in READABLE_TYPES) TypeResolution.Known(text) else TypeResolution.Unsupported
}

internal fun versionOf(data: JsonObject): Int = data["version"]?.jsonPrimitive?.intOrNull ?: 0

/**
 * Mirror one pulled change. Port of `applyChange` in `web/src/db/sync.ts`: never over unsent local
 * work (the push will surface the disagreement), and idempotent on (id, version), because the feed
 * re-delivers rows by design.
 */
suspend fun applyChange(
    db: RepriseDatabase,
    payload: JsonElement,
): ApplyOutcome {
    val document = payload as? JsonObject ?: return ApplyOutcome.UNCLASSIFIED
    val type =
        when (val resolution = resolveType(document)) {
            is TypeResolution.Known -> resolution.type
            TypeResolution.Unsupported -> return ApplyOutcome.UNSUPPORTED
            TypeResolution.Unclassified -> return ApplyOutcome.UNCLASSIFIED
        }
    // `entityType` is envelope, not content: the data is replayed verbatim on push.
    val data = JsonObject(document - "entityType")
    // No id, nothing to key the row by: stored, it would become the row "null".
    val id = (document["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ApplyOutcome.UNCLASSIFIED
    val updatedAt = (document["updatedAt"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    return db.withTransaction {
        if (type != "EXERCISE" && db.outbox().get(type, id) != null) return@withTransaction ApplyOutcome.SKIPPED_PENDING
        val existing = db.mirror().get(type, id)
        if (existing != null && versionOf(Json.parseToJsonElement(existing.data).jsonObject) >= versionOf(data)) {
            return@withTransaction ApplyOutcome.SKIPPED_STALE
        }
        db.mirror().upsert(listOf(MirrorEntity(type, id, updatedAt, null, data.toString())))
        ApplyOutcome.APPLIED
    }
}
