package com.reprise.app.data.sync

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/** The caller's clock, frozen. The engine never reads one of its own. */
const val NOW = "2026-08-26T10:05:00Z"

/**
 * An in-memory database, a [MockWebServer] behind a real [ApiClient], and an engine over both. The
 * server answers pull pages in the order they were queued (the last one repeats, as the PWA's
 * `stubApi` does) and push requests with the queued push answers.
 */
class SyncRig {
    val db: RepriseDatabase = inMemoryDb()
    val outbox = OutboxRepository(db)
    val server = MockWebServer()
    val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val pages = mutableListOf<MockResponse>()
    private val pushes = mutableListOf<MockResponse>()
    private var pageIndex = 0
    var clock: () -> Instant = { Instant.parse(NOW) }

    /** Set to hold the next request whose path contains [gatePath] on the server until released. */
    var gatePath: String? = null
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)

    init {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    val path = request.path.orEmpty()
                    if (gatePath != null && path.contains(gatePath!!)) {
                        gatePath = null
                        entered.countDown()
                        release.await(10, TimeUnit.SECONDS)
                    }
                    return synchronized(this@SyncRig) {
                        when {
                            path.contains("/sync/pull") -> pages[minOf(pageIndex++, pages.lastIndex)]
                            path.contains("/sync/push") -> pushes.removeFirstOrNull() ?: answer(500, "{}")
                            else -> answer(404, "{}")
                        }
                    }
                }
            }
        server.start()
    }

    val api = ApiClient(server.url("/api/v1").toString().trimEnd('/'), MemoryTokenStore(StoredTokens("t", "r")))

    /** What the engine runs after each successful pull; the app reads the account's units there. */
    var afterPull: suspend () -> Unit = {}
    val engine by lazy { SyncEngine(db, api, outbox, afterPull = { afterPull() }) { clock() } }

    fun answer(
        code: Int,
        body: String,
    ): MockResponse = MockResponse().setResponseCode(code).setBody(body)

    fun page(
        changes: List<JsonElement> = emptyList(),
        deletions: List<JsonElement> = emptyList(),
        nextCursor: String = "c1",
        hasMore: Boolean = false,
        serverTime: String = "2026-08-26T10:05:01Z",
        omittedTypes: JsonElement? = null,
    ) = apply {
        val body =
            buildJsonObject {
                put("changes", JsonArray(changes))
                put("deletions", JsonArray(deletions))
                put("nextCursor", nextCursor)
                put("hasMore", hasMore)
                put("serverTime", serverTime)
                omittedTypes?.let { put("omittedTypes", it) }
            }
        synchronized(this) { pages += answer(200, body.toString()) }
    }

    fun failPull(code: Int) = apply { synchronized(this) { pages += answer(code, "{}") } }

    fun failPush(code: Int) = apply { synchronized(this) { pushes += answer(code, "{}") } }

    fun pushAnswer(
        applied: List<String> = emptyList(),
        conflicts: List<JsonElement> = emptyList(),
    ) = apply {
        val body =
            buildJsonObject {
                put("applied", JsonArray(applied.map(::JsonPrimitive)))
                put("conflicts", JsonArray(conflicts))
                put("serverTime", NOW)
            }
        synchronized(this) { pushes += answer(200, body.toString()) }
    }

    fun pullRequests() = requests.filter { it.path.orEmpty().contains("/sync/pull") }

    fun pushBodies() =
        requests
            .filter {
                it.path.orEmpty().contains("/sync/push")
            }.map { Json.parseToJsonElement(it.body.clone().readUtf8()).jsonObject }

    suspend fun mirrored(
        type: String,
        id: String,
    ): JsonObject? = db.mirror().get(type, id)?.let { Json.parseToJsonElement(it.data).jsonObject }

    suspend fun seed(
        type: String,
        id: String,
        data: JsonObject,
    ) = db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-08-26T10:00:00Z", null, data.toString())))

    fun close() {
        db.close()
        server.shutdown()
    }
}

fun routine(
    id: String = "r1",
    version: Int = 2,
    name: String = "Push Day",
    typed: Boolean = true,
) = buildJsonObject {
    if (typed) put("entityType", "ROUTINE")
    put("id", id)
    put("name", name)
    put("exercises", JsonArray(emptyList()))
    put("version", version)
    put("updatedAt", "2026-08-26T10:00:00Z")
}

fun deletion(
    type: JsonElement,
    id: String,
) = buildJsonObject {
    put("entityType", type)
    put("entityId", id)
    put("deletedAt", NOW)
}

fun conflict(
    id: String,
    reason: String,
    type: String = "ROUTINE",
    serverVersion: Int? = 3,
    serverPayload: JsonElement? = buildJsonObject { put("name", "theirs") },
) = buildJsonObject {
    put("entityType", type)
    put("entityId", id)
    put("reason", reason)
    serverVersion?.let { put("serverVersion", it) }
    serverPayload?.let { put("serverPayload", it) }
}
