package com.reprise.core.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull

@Serializable
data class FieldError(
    val field: String,
    val message: String,
)

/** RFC 9457 Problem Details plus this API's `errors` and `traceId`. */
@Serializable
data class Problem(
    val status: Int,
    val type: String? = null,
    val title: String,
    val detail: String,
    val code: String? = null,
    val traceId: String? = null,
    val retryAfterSeconds: Long? = null,
    val errors: List<FieldError> = emptyList(),
)

/** The server answered with a non-success status. */
class ProblemException(
    val problem: Problem,
) : Exception(problem.detail)

private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L // what the PWA's Number.isSafeInteger accepts

private fun JsonElement?.asString(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.content

private fun JsonElement?.asRetrySeconds(): Long? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it in 0..MAX_SAFE_INTEGER }

private fun parseFieldErrors(value: JsonElement?): List<FieldError> =
    runCatching { value?.jsonArray }.getOrNull().orEmpty().mapNotNull { entry ->
        val fields = entry as? JsonObject ?: return@mapNotNull null
        val field = fields["field"].asString()
        val message = fields["message"].asString()
        if (field != null && message != null) FieldError(field, message) else null
    }

/**
 * Nothing here trusts the body: a gateway can answer HTML, a proxy can truncate JSON, a later server
 * can add a field. All of them produce a usable [Problem] and none throws. Port of `parseProblem` in
 * `web/src/api/problem.ts`; the shared cases are `contract/problem-parsing.json`.
 */
fun parseProblem(
    status: Int,
    retryAfterHeader: String?,
    body: JsonElement?,
): Problem {
    val document = body as? JsonObject ?: JsonObject(emptyMap())
    val retryAfter =
        document["retryAfterSeconds"].asRetrySeconds()
            ?: retryAfterHeader?.trim()?.toLongOrNull()?.takeIf { it in 0..MAX_SAFE_INTEGER }
    val title = document["title"].asString()
    return Problem(
        status = status,
        type = document["type"].asString(),
        title = title ?: "Request failed with status $status",
        detail = document["detail"].asString() ?: title ?: "The server returned an unexpected response (HTTP $status).",
        code = document["code"].asString(),
        traceId = document["traceId"].asString(),
        retryAfterSeconds = retryAfter,
        errors = parseFieldErrors(document["errors"]),
    )
}
