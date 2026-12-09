package com.reprise.app.data.api

import com.reprise.core.api.model.TokenPairResponse
import com.reprise.core.api.parseProblem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSink
import okio.source
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** The server answered with a non-success status; one type, so `core`'s `statsView` recognises it. */
typealias ProblemException = com.reprise.core.api.ProblemException

/** The session is genuinely over: the server refused the refresh token itself. */
class SessionExpiredException : Exception("Session expired")

/** Defaults for the client the app builds. Redirects are refused: one could carry the bearer to another host. */
fun defaultHttpClient(): OkHttpClient =
    OkHttpClient
        .Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

private data class Reply(
    val code: Int,
    val retryAfter: String?,
    val body: JsonElement?,
)

sealed interface UploadPart {
    /** [openStream] supplies a fresh stream for each attempt, including a replay after a 401. */
    data class File(
        val name: String,
        val filename: String,
        val mediaType: String,
        val openStream: () -> InputStream,
    ) : UploadPart

    data class Text(
        val name: String,
        val value: String,
    ) : UploadPart
}

/**
 * Port of `web/src/api/client.ts` with the Android rules from the 55a spec: the bearer comes from
 * memory; a 401 triggers one single-flight refresh and one replay; a refresh the server refuses
 * clears the credentials and emits on [signedOut]. Writes are never retried; reads get one retry on
 * a 5xx and none on a 429.
 */
class ApiClient(
    private val baseUrl: String,
    private val tokens: TokenStore,
    private val http: OkHttpClient = defaultHttpClient(),
    private val onSessionExpired: () -> Unit = {},
) {
    // One refresh at a time. The API rotates refresh tokens, so a second concurrent refresh would
    // end the session; a caller that waited re-reads the store and uses what the first one wrote.
    private val refreshLock = Mutex()
    private val signedOutEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val signedOut: SharedFlow<Unit> = signedOutEvents

    suspend fun request(
        method: String,
        path: String,
        body: JsonElement? = null,
        ifMatch: Int? = null,
    ): JsonElement? = authenticated(method, path, body?.asJsonBody(), ifMatch)

    /** Streams the response into the caller's open [sink]. The caller owns the sink. */
    suspend fun download(
        path: String,
        sink: OutputStream,
    ) {
        authenticated("GET", path) { body ->
            body.byteStream().copyTo(sink, bufferSize = 8 * 1024)
            null
        }
    }

    suspend fun upload(
        path: String,
        parts: List<UploadPart>,
    ): JsonElement? = authenticated("POST", path, multipartBody(parts))

    private suspend fun authenticated(
        method: String,
        path: String,
        body: RequestBody? = null,
        ifMatch: Int? = null,
        client: OkHttpClient = http,
        readSuccess: (ResponseBody) -> JsonElement? = ::readJson,
    ): JsonElement? {
        val stored = tokens.read()
        var reply = send(method, path, body, stored?.accessToken, ifMatch, client, readSuccess)
        if (reply.code == 401) {
            val fresh = refresh(stored?.refreshToken)
            reply = send(method, path, body, fresh.accessToken, ifMatch, client, readSuccess)
            if (reply.code == 401) expire()
        }
        return reply.bodyOrThrow()
    }

    /** No bearer, no refresh, no retry: a 401 here is a wrong password, not an expired session. */
    suspend fun unauthenticated(
        method: String,
        path: String,
        body: JsonElement? = null,
    ): JsonElement? = once(method, path, body?.asJsonBody(), null).bodyOrThrow()

    /** [heldRefresh]: the refresh token this request started with; null when none was stored. */
    private suspend fun refresh(heldRefresh: String?): StoredTokens =
        refreshLock.withLock {
            val current = tokens.read() ?: expire()
            // A rotated refresh token means another caller refreshed while this one waited. Compared on
            // the refresh token: after a cold start no access token is held, so that cannot tell.
            if (heldRefresh != null && current.refreshToken != heldRefresh) return current

            val body =
                JsonObject(mapOf("refreshToken" to JsonPrimitive(current.refreshToken))).asJsonBody()
            val reply =
                once("POST", "/auth/refresh", body, null, http.newBuilder().callTimeout(15, TimeUnit.SECONDS).build())
            // Only a refusal ends the session; a 5xx is the server failing to judge the token at all.
            if (reply.code == 400 || reply.code == 401) expire()
            val pair = reply.bodyOrThrow()?.let { Json.decodeFromJsonElement(TokenPairResponse.serializer(), it) }
            val next =
                StoredTokens(
                    pair?.accessToken,
                    pair?.refreshToken ?: throw ProblemException(parseProblem(reply.code, null, null)),
                )
            tokens.write(next)
            next
        }

    private suspend fun expire(): Nothing {
        tokens.clear()
        onSessionExpired()
        signedOutEvents.tryEmit(Unit)
        throw SessionExpiredException()
    }

    private suspend fun send(
        method: String,
        path: String,
        body: RequestBody?,
        token: String?,
        ifMatch: Int?,
        client: OkHttpClient,
        readSuccess: (ResponseBody) -> JsonElement?,
    ): Reply {
        val first = once(method, path, body, token, client, ifMatch, readSuccess)
        val isRead = method == "GET" || method == "HEAD"
        return if (isRead && first.code in 500..599) {
            once(method, path, body, token, client, ifMatch, readSuccess)
        } else {
            first
        }
    }

    private suspend fun once(
        method: String,
        path: String,
        body: RequestBody?,
        token: String?,
        client: OkHttpClient = http,
        ifMatch: Int? = null,
        readSuccess: (ResponseBody) -> JsonElement? = ::readJson,
    ): Reply {
        val requestBody = body ?: EMPTY_BODY.takeIf { method == "POST" }
        val request =
            Request
                .Builder()
                .url(baseUrl + path)
                .method(method, requestBody)
                .apply {
                    token?.let { header("Authorization", "Bearer $it") }
                    ifMatch?.let { header("If-Match", it.toString()) }
                }.build()
        // Enqueued, not `execute()`d: a blocking call ignores coroutine cancellation, so a caller's
        // timeout (sign-out's 5 s) could not end it. Cancelling the coroutine cancels the call.
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val reply =
                            runCatching {
                                response.use {
                                    val result = if (it.isSuccessful) readSuccess(it.body) else readJson(it.body)
                                    Reply(it.code, it.header("Retry-After"), result)
                                }
                            }
                        continuation.resumeWith(reply)
                    }
                },
            )
        }
    }

    private fun JsonElement.asJsonBody(): RequestBody =
        Json.encodeToString(JsonElement.serializer(), this).toRequestBody(JSON)

    private fun readJson(body: ResponseBody): JsonElement? = parse(body.string())

    private fun parse(text: String): JsonElement? =
        if (text.isEmpty()) {
            null
        } else {
            runCatching {
                Json.parseToJsonElement(text)
            }.getOrElse { JsonPrimitive(text) }
        }

    private fun Reply.bodyOrThrow(): JsonElement? {
        if (code !in 200..299) throw ProblemException(parseProblem(code, retryAfter, body.takeIf { it !is JsonNull }))
        return body
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val EMPTY_BODY = ByteArray(0).toRequestBody()
    }
}

private fun multipartBody(parts: List<UploadPart>): RequestBody {
    val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
    for (part in parts) {
        when (part) {
            is UploadPart.Text -> builder.addFormDataPart(part.name, part.value)
            is UploadPart.File -> builder.addFormDataPart(part.name, part.filename, part.asRequestBody())
        }
    }
    val multipart = builder.build()
    return object : RequestBody() {
        // Only ApiClient may resend an upload, after a successful 401 refresh.
        override fun isOneShot() = true

        override fun contentType() = multipart.contentType()

        override fun contentLength() = multipart.contentLength()

        override fun writeTo(sink: BufferedSink) = multipart.writeTo(sink)
    }
}

private fun UploadPart.File.asRequestBody(): RequestBody {
    val type = mediaType.toMediaType()
    return object : RequestBody() {
        override fun contentType() = type

        override fun writeTo(sink: BufferedSink) {
            openStream().source().use { sink.writeAll(it) }
        }
    }
}

internal fun encodeUrlComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

internal fun queryPath(
    path: String,
    vararg params: Pair<String, String?>,
): String {
    val query = params.mapNotNull { (key, value) -> value?.let { "$key=${encodeUrlComponent(it)}" } }.joinToString("&")
    return if (query.isEmpty()) path else "$path?$query"
}

@PublishedApi
internal val responseJson = Json { ignoreUnknownKeys = true }

internal inline fun <reified T> JsonElement?.decodeBody(): T =
    responseJson.decodeFromJsonElement(checkNotNull(this) { "The server did not return a response body." })
