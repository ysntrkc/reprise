package com.reprise.core.session

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * The server omits null fields (`default-property-inclusion: non_null`), so an absent key and an
 * explicit null mean the same thing here, and a field the server adds later is ignored rather than
 * making the row unreadable. Port of `web/src/features/session/mirror.ts`.
 */
private val mirrorJson =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

/**
 * The mirrored session, or null when the row is not a session at all (a missing required field, a
 * status or kind this app does not know). A caller holding null has a corrupt row and says so.
 */
fun parseMirroredSession(data: JsonObject): Session? =
    try {
        mirrorJson.decodeFromJsonElement(Session.serializer(), data)
    } catch (e: IllegalArgumentException) {
        // SerializationException is one: a missing field, an unknown status or kind.
        null
    }

/** The push payload: every key the web sends, nulls spelled out, `reopenedAt` only when set. */
fun encodeSession(session: Session): JsonObject =
    sessionJson.encodeToJsonElement(Session.serializer(), session) as JsonObject
