package com.reprise.app.share

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.settings.OfflineException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class ShareApiTest {
    private val server = MockWebServer()
    private val online = MutableStateFlow(true)
    private val api = ShareApi(ApiClient(server.url("/api/v1").toString(), MemoryTokenStore()), online)

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun should_fetchEveryPage_when_listingIncomingAndOutgoingShares() =
        runTest {
            // Given
            repeat(2) {
                reply("""{"items":[{"id":"first"}],"hasMore":true,"nextCursor":"a+/="}""")
                reply("""{"items":[{"id":"second"}],"hasMore":false,"nextCursor":"ignored"}""")
            }

            // When
            val incoming = api.listIncoming()
            val outgoing = api.listOutgoing("routine/id")

            // Then
            assertEquals(listOf("first", "second"), incoming.map { it.id })
            assertEquals(listOf("first", "second"), outgoing.map { it.id })
            val incomingPath = "/api/v1/routine-shares/incoming?limit=50"
            val outgoingPath = "/api/v1/routine-shares/outgoing?routineId=routine%2Fid&limit=50"
            assertEquals(
                listOf(
                    incomingPath,
                    "$incomingPath&cursor=a%2B%2F%3D",
                    outgoingPath,
                    "$outgoingPath&cursor=a%2B%2F%3D",
                ),
                List(4) { request().path },
            )
        }

    @Test
    fun should_sendTheEmailAndLinkBodies_when_sharingARoutine() =
        runTest {
            // Given
            server.enqueue(MockResponse().setResponseCode(204))
            reply("""{"url":"https://app.example/share/$TOKEN","futureField":true}""")

            // When
            api.sendByEmail("routine/id", "a@example.test")
            val link = api.createLink("routine/id", reusable = true, expiresInDays = 7)

            // Then
            for (body in listOf("""{"email":"a@example.test"}""", """{"link":{"reusable":true,"expiresInDays":7}}""")) {
                val request = request()
                assertEquals("POST", request.method)
                assertEquals("/api/v1/routines/routine%2Fid/shares", request.path)
                assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(request.body.readUtf8()))
            }
            assertEquals("https://app.example/share/$TOKEN", link.url)
        }

    @Test
    fun should_useShareIdAndTokenRoutes_when_previewingOrChangingAShare() =
        runTest {
            // Given
            repeat(2) { reply("""{"routineName":"Push"}""") }
            repeat(2) { reply("""{"routineId":"copy"}""") }
            repeat(2) { server.enqueue(MockResponse().setResponseCode(204)) }

            // When
            val incoming = api.previewIncoming("a/b")
            val link = api.previewLink(TOKEN)
            val incomingCopy = api.acceptIncoming("a/b")
            val linkCopy = api.acceptLink(TOKEN)
            api.declineIncoming("a/b")
            api.revoke("a/b")

            // Then
            assertEquals(listOf("Push", "Push"), listOf(incoming.routineName, link.routineName))
            assertEquals(listOf("copy", "copy"), listOf(incomingCopy, linkCopy))
            val idPath = "/api/v1/routine-shares/a%2Fb"
            val tokenPath = "/api/v1/routine-shares/token/$TOKEN"
            assertEquals(
                listOf(
                    "GET" to idPath,
                    "GET" to tokenPath,
                    "POST" to "$idPath/accept",
                    "POST" to "$tokenPath/accept",
                    "POST" to "$idPath/decline",
                    "DELETE" to idPath,
                ),
                List(6) {
                    val request = request()
                    assertEquals(0L, request.bodySize)
                    request.method to request.path
                },
            )
        }

    @Test
    fun should_refuseTheResponse_when_acceptReturnsNoRoutineId() =
        runTest {
            // Given
            for (body in listOf("{}", """{"routineId":""}""", """{"routineId":null}""", "")) reply(body)

            // When
            val failures = List(4) { runCatching { api.acceptIncoming("share-id") }.exceptionOrNull() }

            // Then
            assertEquals(List(4) { "The server did not return the added routine." }, failures.map { it?.message })
        }

    @Test
    fun should_refuseEveryOperationWithoutSendingARequest_when_offline() =
        runTest {
            // Given
            online.value = false
            val operations: List<suspend () -> Unit> =
                listOf(
                    { api.sendByEmail("r", "a@example.test") },
                    { api.createLink("r", reusable = false, expiresInDays = 7) },
                    { api.listIncoming() },
                    { api.listOutgoing("r") },
                    { api.previewIncoming("s") },
                    { api.previewLink(TOKEN) },
                    { api.acceptIncoming("s") },
                    { api.acceptLink(TOKEN) },
                    { api.declineIncoming("s") },
                    { api.revoke("s") },
                )
            repeat(operations.size * 2) { reply("{}") }

            // When
            val failures = operations.map { runCatching { it() }.exceptionOrNull() }

            // Then
            for (failure in failures) {
                assertTrue(failure is OfflineException)
                assertEquals("Sharing needs a connection", failure?.message)
            }
            assertEquals(0, server.requestCount)
        }

    @Test
    fun should_refusePreviewAndAcceptWithoutSendingARequest_when_theTokenIsInvalid() =
        runTest {
            // Given
            repeat(2) { reply("{}") }

            // When
            val preview = runCatching { api.previewLink("../bad") }.exceptionOrNull()
            val accept = runCatching { api.acceptLink("../bad") }.exceptionOrNull()

            // Then
            assertTrue(preview is IllegalArgumentException)
            assertTrue(accept is IllegalArgumentException)
            assertEquals(0, server.requestCount)
        }

    private fun reply(body: String) = server.enqueue(MockResponse().setBody(body))

    private fun request() = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))

    private companion object {
        val TOKEN = "a".repeat(43)
    }
}
