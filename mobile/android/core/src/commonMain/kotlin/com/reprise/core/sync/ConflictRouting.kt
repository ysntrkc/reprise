package com.reprise.core.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Instant

@Serializable
enum class Routing {
    @SerialName("ask-user")
    ASK_USER,

    @SerialName("drop")
    DROP,

    @SerialName("dead-letter")
    DEAD_LETTER,

    @SerialName("retry")
    RETRY,
}

/** One refused mutation. `reason` stays a string: a reason newer than this build must still route. */
data class PushConflict(
    val reason: String,
    val serverVersion: Int? = null,
    val serverPayload: JsonElement? = null,
    val stampVersion: Int? = null,
    val stampMutationId: String? = null,
)

/**
 * What the client does with each refusal. Port of `routeConflict` in `web/src/db/conflicts.ts`; the
 * shared cases are `contract/conflict-routing.json`.
 */
fun routeConflict(
    reason: String,
    operation: SyncOperation,
): Routing {
    val deleting = operation == SyncOperation.DELETE
    return when (reason) {
        // A delete that meets a tombstone has nothing left to decide.
        "DELETED" -> if (deleting) Routing.DROP else Routing.ASK_USER

        "VERSION_MISMATCH", "REOPEN_WINDOW_CLOSED" -> Routing.ASK_USER

        // A DELETE of a row that never existed is inert; an UPSERT with a base version is a lost edit.
        "NOT_FOUND" -> if (deleting) Routing.DROP else Routing.DEAD_LETTER

        "FORBIDDEN", "MALFORMED" -> Routing.DEAD_LETTER

        "APPLY_FAILED", "UNRESOLVED_REFERENCE" -> Routing.RETRY

        // Visible, never a silent drop of the queued write.
        else -> Routing.DEAD_LETTER
    }
}

data class OwnPush(
    val serverVersion: Int,
    val isThisRecord: Boolean,
)

/**
 * Whether a version mismatch is this device meeting its own earlier push (applied, answer lost),
 * and if so the server version that push produced. Port of `ownEarlierPush`: the server copy's
 * mutation id must match a sent id. Only legacy-only sends can fall back to `clientUpdatedAt`.
 * The version must have advanced past the base with no writes since the stamp. Without a stamp
 * version, require exactly one version past the base, counting a create from -1 to 0.
 */
fun ownEarlierPush(
    conflict: PushConflict,
    queued: OutboxMutation,
): OwnPush? {
    if (conflict.reason != "VERSION_MISMATCH") return null
    val serverVersion = conflict.serverVersion ?: return null
    val base = queued.baseVersion ?: -1
    if (serverVersion <= base) return null
    if (serverVersion != (conflict.stampVersion ?: base + 1)) return null
    conflict.stampMutationId?.let { id ->
        if (id !in queued.sentMutationIds.orEmpty()) return null
        return OwnPush(serverVersion, queued.mutationId == id)
    }
    if (!queued.sentMutationIds.isNullOrEmpty()) return null
    val stamp =
        ((conflict.serverPayload as? JsonObject)?.get("clientUpdatedAt") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content ?: return null
    val serverInstant = instantOrNull(stamp) ?: return null
    if (queued.sentStamps.orEmpty().none { instantOrNull(it) == serverInstant }) return null
    return OwnPush(serverVersion, instantOrNull(queued.clientUpdatedAt) == serverInstant)
}

// To the millisecond, as the web's Date.parse: PostgreSQL returns microseconds, and a device may send nanoseconds.
private fun instantOrNull(text: String): Long? = runCatching { Instant.parse(text).toEpochMilliseconds() }.getOrNull()
