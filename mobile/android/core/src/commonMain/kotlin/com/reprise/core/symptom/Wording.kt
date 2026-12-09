package com.reprise.core.symptom

import com.reprise.core.exercise.jsTrim
import com.reprise.core.formatIsoDay
import com.reprise.core.jsString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val SUMMARY_LIMIT = 80
private val lineBreak = Regex("\r?\n")

/*
 * One-line summaries of a symptom or an issue for the conflict sheet, port of the web's
 * `features/symptom/summary.ts`. They read the document as unknown JSON, so a field of the wrong
 * type is left out rather than refused.
 */

private fun JsonElement?.field(key: String): JsonElement? = (this as? JsonObject)?.get(key)

private fun JsonElement?.words(key: String): String? =
    (field(key) as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.let(::jsTrim)
        ?.takeIf { it.isNotEmpty() }

fun summariseSymptom(payload: JsonElement?): String {
    val severity =
        (payload.field("severity") as? JsonPrimitive)
            ?.takeUnless { it.isString }
            ?.doubleOrNull
            ?.let { "${jsString(it)}/10" }
    val parts =
        listOfNotNull(
            payload.words("occurredOn")?.let(::formatIsoDay),
            payload.words("bodyRegion")?.let(::regionLabel),
            severity,
            payload
                .words("description")
                ?.split(lineBreak, 2)
                ?.first()
                ?.take(SUMMARY_LIMIT),
        )
    return parts.joinToString(" · ").ifEmpty { "Symptom details unavailable" }
}

fun summariseIssue(payload: JsonElement?): String {
    val resolved = payload.field("resolvedOn").let { it != null && it !is JsonNull }
    return listOfNotNull(
        (payload.words("title") ?: "Issue details unavailable").take(SUMMARY_LIMIT),
        payload.words("bodyRegion")?.let(::regionLabel),
        if (resolved) "Resolved" else "Open",
    ).joinToString(" · ")
}
