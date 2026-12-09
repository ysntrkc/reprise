package com.reprise.core

import com.reprise.core.session.sessionJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.double
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals

/** Reads typed values out of case files; a missing nullable field is null. */
internal val caseJson = Json { explicitNulls = false }

internal inline fun <reified T> JsonElement.decoded(): T = caseJson.decodeFromJsonElement(this)

/** Encodes as the client writes: every null spelled out, optional fields left out. */
internal inline fun <reified T> encoded(value: T): JsonElement = sessionJson.encodeToJsonElement(value)

internal fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

internal fun JsonObject.textOrNull(key: String) = this[key]?.jsonPrimitive?.contentOrNull

internal fun JsonObject.d(key: String) = getValue(key).jsonPrimitive.double

internal fun JsonObject.texts(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

/** A row whose document is not an object cannot exist in the Room mirror; the web's guard for one drops it too. */
internal fun JsonElement.rows(): List<MirrorRow> =
    jsonArray.map { it.jsonObject }.mapNotNull { row ->
        (row["data"] as? JsonObject)?.let { MirrorRow(row.text("id"), it) }
    }

internal fun JsonObject.rows(key: String = "sessions") = getValue(key).rows()

/** Runs every case of every group in [file] through its runner; every group must have one. */
internal fun runCases(
    file: String,
    run: Map<String, (JsonObject) -> JsonElement>,
    absoluteTolerance: Double = 0.0,
) {
    val document = contractDocument(file)
    assertEquals(emptySet(), document.keys - run.keys, "$file groups with no runner")
    document.forEach { (key, cases) ->
        cases.jsonArray.map { it.jsonObject }.forEach { case ->
            // Given / When / Then
            assertJsonEquals(
                case.getValue("expected"),
                run.getValue(key)(case),
                "$key: ${case.text("name")}",
                absoluteTolerance = absoluteTolerance,
            )
        }
    }
}
