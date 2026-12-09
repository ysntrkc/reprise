package com.reprise.app.auth

import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.db.inMemoryDb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A real [AuthRepository] over an in-memory database and a [MockWebServer], a [AuthViewModel] on a
 * clock the test moves, and the requests the server saw. Answers are served in queue order; while
 * [hold] is set, the server keeps the request open until [release].
 */
class AuthRig {
    val db = inMemoryDb()
    val server = MockWebServer()
    val tokens = MemoryTokenStore()
    val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val answers = Collections.synchronizedList(mutableListOf<MockResponse>())
    private var gate: CountDownLatch? = null
    var syncsStarted = 0
    var syncsStopped = 0
    var nowMillis = 1_000_000L

    init {
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    gate?.await(10, TimeUnit.SECONDS)
                    return synchronized(
                        answers,
                    ) { if (answers.isEmpty()) MockResponse().setResponseCode(500) else answers.removeAt(0) }
                }
            }
    }

    val repository =
        AuthRepository(
            db = db,
            api = ApiClient(server.url("/api/v1").toString().trimEnd('/'), tokens),
            tokens = tokens,
            onSignedIn = { syncsStarted++ },
            stopSync = { syncsStopped++ },
        )
    val viewModel = AuthViewModel(repository, now = { nowMillis })

    fun answer(response: MockResponse) {
        answers += response
    }

    fun answerPair(userId: String = "u1") =
        answer(json(200, """{"accessToken":"a","refreshToken":"r","expiresIn":900,"user":{"id":"$userId"}}"""))

    fun answerProblem(
        status: Int,
        detail: String,
        extra: String = "",
        retryAfter: String? = null,
    ) = answer(
        json(
            status,
            """{"status":$status,"title":"t","detail":"$detail","traceId":"abc"$extra}""",
            "application/problem+json",
        ).apply { retryAfter?.let { setHeader("Retry-After", it) } },
    )

    fun hold() {
        gate = CountDownLatch(1)
    }

    fun release() {
        gate?.countDown()
    }

    fun body(index: Int = 0): JsonObject = Json.parseToJsonElement(requests[index].body.clone().readUtf8()).jsonObject

    fun close() {
        release()
        db.close()
        server.shutdown()
    }

    private fun json(
        status: Int,
        body: String,
        type: String = "application/json",
    ) = MockResponse().setResponseCode(status).setHeader("Content-Type", type).setBody(body)
}

/** A field's autofill hints. `ContentType`s combined with `+` have no `equals`, so compare the hints. */
fun hasAutofillHints(vararg hints: String): SemanticsMatcher =
    SemanticsMatcher("autofill hints ${hints.toList()}") { node ->
        val type =
            node.config.getOrElseNullable(SemanticsProperties.ContentType) { null } ?: return@SemanticsMatcher false
        autofillHints(type) == hints.toSet()
    }

@Suppress("UNCHECKED_CAST")
private fun autofillHints(type: ContentType): Set<String> =
    type.javaClass
        .getMethod("getAndroidAutofillHints")
        .apply { isAccessible = true }
        .invoke(type) as Set<String>

/**
 * Wait on the wall clock. Under Robolectric `waitUntil` counts the paused main clock, so work on
 * OkHttp's and Room's own threads can outlast its timeout without the test having waited at all.
 * 30 s, not 10: a starved CI runner took over 10 s to compose a class's first bottom sheet.
 */
fun ComposeContentTestRule.await(condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + 30_000
    while (true) {
        waitForIdle()
        if (condition()) return
        check(System.currentTimeMillis() < deadline) { "Condition still not met after 30 s" }
        Thread.sleep(20)
    }
}

fun ComposeContentTestRule.awaitText(text: String) =
    await {
        onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
    }
