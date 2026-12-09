package com.reprise.app.tools

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.settings.OfflineException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import java.util.concurrent.TimeUnit

abstract class ToolApiFixture {
    protected val server = MockWebServer().apply { start() }
    protected val online = MutableStateFlow(true)
    protected val client = ApiClient(server.url("/api/v1").toString(), MemoryTokenStore(StoredTokens("t", "r")))
    protected open val requestCount: Int
        get() = server.requestCount

    @After
    fun tearDown() = server.close()

    protected fun reply(
        body: String = "",
        status: Int = 200,
    ) {
        val response =
            MockResponse
                .Builder()
                .code(status)
                .body(body)
                .build()
        server.enqueue(response)
    }

    protected fun request(
        method: String,
        path: String,
    ): RecordedRequest =
        checkNotNull(takeRequest()).also {
            assertEquals(method, it.method)
            assertEquals("/api/v1$path", it.target)
            assertEquals("Bearer t", it.headers["Authorization"])
        }

    protected open fun takeRequest(): RecordedRequest? = server.takeRequest(1, TimeUnit.SECONDS)

    protected fun assertJson(
        method: String,
        path: String,
        body: String,
    ) {
        val sent = checkNotNull(request(method, path).body).utf8()
        assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(sent))
    }

    protected suspend fun assertOffline(
        message: String,
        block: suspend () -> Unit,
    ) {
        val failure = runCatching { block() }.exceptionOrNull() as OfflineException
        assertEquals(message, failure.message)
        assertEquals(0, requestCount)
    }

    protected suspend fun assertProblem(
        status: Int,
        detail: String,
        block: suspend () -> Unit,
    ): ProblemException {
        val failure = runCatching { block() }.exceptionOrNull() as ProblemException
        assertEquals(status, failure.problem.status)
        assertEquals(detail, failure.problem.detail)
        return failure
    }
}
