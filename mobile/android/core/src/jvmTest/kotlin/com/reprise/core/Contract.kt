package com.reprise.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.fail

/** A whole file in `contract/`, shared with the PWA (`contract/README.md`). */
internal fun contractDocument(file: String): JsonObject {
    val dir = checkNotNull(System.getProperty("reprise.contract.dir")) { "reprise.contract.dir is not set" }
    return Json.parseToJsonElement(File(dir, file).readText()).jsonObject
}

/** The cases under [key] in a file in `contract/`. */
internal fun contractCases(
    file: String,
    key: String,
): List<JsonObject> {
    val cases: JsonArray = contractDocument(file).getValue(key).jsonArray
    check(cases.isNotEmpty()) { "$file has no $key cases" }
    return cases.map { it.jsonObject }
}

/**
 * JSON equality where numbers compare by value: the web writes `60`, Kotlin writes `60.0`, and both
 * mean the same weight. Keys must match exactly, so an omitted field is not an explicit null.
 */
internal fun assertJsonEquals(
    expected: JsonElement,
    actual: JsonElement,
    message: String,
    at: String = "$",
    absoluteTolerance: Double = 0.0,
) {
    when {
        expected is JsonObject && actual is JsonObject -> {
            assertEquals(expected.keys, actual.keys, "$message: keys at $at")
            expected.forEach { (k, v) -> assertJsonEquals(v, actual.getValue(k), message, "$at.$k", absoluteTolerance) }
        }

        expected is JsonArray && actual is JsonArray -> {
            assertEquals(expected.size, actual.size, "$message: size at $at")
            expected.indices.forEach {
                assertJsonEquals(expected[it], actual[it], message, "$at[$it]", absoluteTolerance)
            }
        }

        expected is JsonNull || actual is JsonNull -> {
            assertEquals(expected, actual, "$message at $at")
        }

        expected is JsonPrimitive && actual is JsonPrimitive && !expected.isString && expected.doubleOrNull != null -> {
            assertEquals(expected.doubleOrNull!!, actual.doubleOrNull!!, absoluteTolerance, "$message at $at")
        }

        expected is JsonPrimitive && actual is JsonPrimitive -> {
            assertEquals(expected, actual, "$message at $at")
        }

        else -> {
            fail("$message: $expected is not $actual at $at")
        }
    }
}
