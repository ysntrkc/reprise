package com.reprise.app.data.api

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ApiClientTest {
    private val server = MockWebServer()
    private val tokens = MemoryTokenStore(StoredTokens("old", "refresh-1"))
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server.start()
        client = ApiClient(server.url("/api/v1").toString().trimEnd('/'), tokens)
    }

    @After
    fun tearDown() = server.shutdown()

    private fun reply(
        code: Int,
        body: String,
        vararg headers: Pair<String, String>,
    ) = MockResponse().setResponseCode(code).setBody(body).also { r -> headers.forEach { (k, v) -> r.addHeader(k, v) } }

    private fun refreshBody(
        access: String,
        refresh: String,
    ) = """{"accessToken":"$access","refreshToken":"$refresh"}"""

    private suspend inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("expected ${T::class.simpleName}")
        error("unreachable")
    }

    @Test
    fun should_sendTheBearer_when_theClientHoldsAnAccessToken() =
        runTest {
            // Given
            server.enqueue(reply(200, """{"ok":true}"""))

            // When
            val body = client.request("GET", "/places")

            // Then
            assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
            assertEquals(JsonPrimitive(true), (body as JsonObject)["ok"])
        }

    @Test
    fun should_refreshAndReplayOnce_when_theServerAnswers401() =
        runTest {
            // Given
            server.enqueue(reply(401, "{}"))
            server.enqueue(reply(200, refreshBody("new", "refresh-2")))
            server.enqueue(reply(200, """{"ok":true}"""))

            // When
            client.request("GET", "/places")

            // Then: the refresh spends the stored refresh token, the replay carries the new bearer
            server.takeRequest()
            val refresh = server.takeRequest()
            assertEquals("/api/v1/auth/refresh", refresh.path)
            assertTrue(refresh.body.readUtf8().contains("refresh-1"))
            assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
            assertEquals(StoredTokens("new", "refresh-2"), tokens.read())
        }

    @Test
    fun should_refreshOnce_when_twoRequestsMeetA401Together() =
        runTest {
            // Given: the API rotates refresh tokens, so a second refresh would end the session
            val refreshes = AtomicInteger()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path!!.endsWith("/auth/refresh") -> {
                                refreshes.incrementAndGet()
                                reply(200, refreshBody("new", "refresh-2")).setBodyDelay(200, TimeUnit.MILLISECONDS)
                            }

                            request.getHeader("Authorization") == "Bearer new" -> {
                                reply(200, "{}")
                            }

                            else -> {
                                reply(401, "{}")
                            }
                        }
                }

            // When
            listOf(async { client.request("GET", "/a") }, async { client.request("GET", "/b") }).awaitAll()

            // Then
            assertEquals(1, refreshes.get())
        }

    @Test
    fun should_refreshOnce_when_twoRequestsMeetA401AfterAColdStart() =
        runTest {
            // Given: after a cold start no access token is held, only the stored refresh token
            tokens.write(StoredTokens(null, "refresh-1"))
            val refreshes = AtomicInteger()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        when {
                            request.path!!.endsWith("/auth/refresh") -> {
                                refreshes.incrementAndGet()
                                val next = "refresh-${refreshes.get() + 1}"
                                reply(200, refreshBody("new", next)).setBodyDelay(200, TimeUnit.MILLISECONDS)
                            }

                            request.getHeader("Authorization") == "Bearer new" -> {
                                reply(200, "{}")
                            }

                            else -> {
                                reply(401, "{}")
                            }
                        }
                }

            // When
            listOf(async { client.request("GET", "/a") }, async { client.request("GET", "/b") }).awaitAll()

            // Then: the second caller uses what the first one wrote
            assertEquals(1, refreshes.get())
        }

    @Test
    fun should_signOutAndClearTheStore_when_theRefreshIsRefused() =
        runTest {
            // Given
            server.enqueue(reply(401, "{}"))
            server.enqueue(reply(401, "{}"))

            // When
            expect<SessionExpiredException> { client.request("GET", "/places") }

            // Then
            assertNull(tokens.read())
        }

    @Test
    fun should_keepTheSession_when_theRefreshFailsWithA5xx() =
        runTest {
            // Given: a 5xx is the server failing to judge the token at all, not a refusal of it
            server.enqueue(reply(401, "{}"))
            server.enqueue(reply(503, "{}"))

            // When
            val failure = expect<ProblemException> { client.request("GET", "/places") }

            // Then
            assertEquals(503, failure.problem.status)
            assertEquals("refresh-1", tokens.read()?.refreshToken)
        }

    @Test
    fun should_notRetryAWrite_when_theServerAnswers503() =
        runTest {
            // Given
            server.enqueue(reply(503, "{}"))
            server.enqueue(reply(200, "{}"))

            // When
            expect<ProblemException> { client.request("POST", "/places", buildJsonObject { put("name", "Gym") }) }

            // Then
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_retryARead_when_theServerAnswers503Once() =
        runTest {
            // Given
            server.enqueue(reply(503, "{}"))
            server.enqueue(reply(200, """{"ok":true}"""))

            // When
            client.request("GET", "/places")

            // Then
            assertEquals(2, server.requestCount)
        }

    @Test
    fun should_surfaceRetryAfterAndNotRetry_when_theServerAnswers429() =
        runTest {
            // Given
            server.enqueue(reply(429, "{}", "Retry-After" to "90"))

            // When
            val failure = expect<ProblemException> { client.request("GET", "/places") }

            // Then
            assertEquals(90L, failure.problem.retryAfterSeconds)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_treatA3xxAsAnError_when_theServerRedirects() =
        runTest {
            // Given: a redirect could carry the bearer to another host
            server.enqueue(reply(302, "", "Location" to "https://elsewhere.example/"))

            // When
            val failure = expect<ProblemException> { client.request("GET", "/places") }

            // Then
            assertEquals(302, failure.problem.status)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_sendNoBearerAndNeverRefresh_when_theCallIsUnauthenticated() =
        runTest {
            // Given
            server.enqueue(reply(401, """{"title":"Bad credentials","code":"UNAUTHENTICATED"}"""))

            // When
            val failure =
                expect<ProblemException> {
                    client.unauthenticated("POST", "/auth/login", buildJsonObject { put("email", "a@b.c") })
                }

            // Then
            assertNull(server.takeRequest().getHeader("Authorization"))
            assertEquals(1, server.requestCount)
            assertEquals("UNAUTHENTICATED", failure.problem.code)
        }
}
