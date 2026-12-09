package com.reprise.core

import kotlinx.serialization.json.JsonObject

/** A mirrored document with the row metadata used by the core rules. */
data class MirrorRow(
    val id: String,
    val data: JsonObject,
    /** What `If-Match` carries on a later edit. */
    val version: Int = 0,
    val updatedAt: String? = null,
    val deletedAt: String? = null,
)
