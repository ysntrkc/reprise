package com.reprise.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.floor

/*
 * The web reads mirrored documents for inference, progression and the place summary through small zod
 * schemas whose fields are mostly `.nullish()`: missing or null reads as null, and a field of the
 * wrong type refuses the whole document. These readers reproduce that; [lenient] turns a refusal into
 * null.
 */

/** A string field, or null when it is missing, null or not a string: how every client reads a mirrored name. */
fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal class Refused : RuntimeException()

internal inline fun <T> lenient(read: () -> T): T? =
    try {
        read()
    } catch (_: Refused) {
        null
    }

private fun JsonObject.present(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

internal fun JsonElement.asString(): String =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw Refused()

internal fun JsonObject.string(key: String): String? = present(key)?.asString()

internal fun JsonObject.requiredString(key: String): String = string(key) ?: throw Refused()

internal fun JsonObject.number(key: String): Double? =
    present(key)?.let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.doubleOrNull ?: throw Refused() }

// shortcut: a fractional count refuses the document where the web would read it; the server stores these as smallint.
internal fun JsonObject.int(key: String): Int? =
    number(key)?.let {
        if (it == floor(it) &&
            it.isFinite()
        ) {
            it.toInt()
        } else {
            throw Refused()
        }
    }

internal fun JsonObject.boolean(key: String): Boolean? =
    present(key)?.let { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.booleanOrNull ?: throw Refused() }

private fun JsonObject.array(key: String): JsonArray? = present(key)?.let { it as? JsonArray ?: throw Refused() }

internal fun JsonObject.objects(key: String): List<JsonObject> =
    array(key)
        ?.map {
            it as? JsonObject ?: throw Refused()
        }.orEmpty()

internal fun JsonObject.requiredObjects(key: String): List<JsonObject> =
    if (present(key) ==
        null
    ) {
        throw Refused()
    } else {
        objects(key)
    }

/** A nullish array of strings; null when absent. */
internal fun JsonObject.strings(key: String): List<String>? = array(key)?.map { it.asString() }
