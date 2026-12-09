package com.reprise.app.data.api

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ApiClientTransferTest {
    private val server = MockWebServer()
    private val tokens = MemoryTokenStore(StoredTokens("old", "refresh-1"))
    private lateinit var client: ApiClient

    @Before
    fun setUp() {
        server.start()
        client = ApiClient(server.url("/api/v1").toString().trimEnd('/'), tokens)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun should_downloadWithTheNewBearer_when_theFirstGetReturns401() =
        runTest {
            // Given
            enqueue(401, "{}")
            enqueueRefresh()
            enqueue(200, "archive bytes")
            val sink = ByteArrayOutputStream()

            // When
            client.download("/export/archive", sink)

            // Then
            assertEquals("archive bytes", sink.toString("UTF-8"))
            assertEquals("Bearer old", takeRequest().headers["Authorization"])
            assertEquals("/api/v1/auth/refresh", takeRequest().target)
            assertEquals("Bearer new", takeRequest().headers["Authorization"])
            assertEquals(3, server.requestCount)
        }

    @Test
    fun should_retryTheDownload_when_theFirstGetReturns503() =
        runTest {
            // Given
            enqueue(503, """{"detail":"Try again"}""")
            enqueue(200, "archive bytes")
            val sink = ByteArrayOutputStream()

            // When
            client.download("/export/archive", sink)

            // Then
            assertEquals("archive bytes", sink.toString("UTF-8"))
            assertEquals(2, server.requestCount)
        }

    @Test
    fun should_surfaceTheSecondFailure_when_bothGetsReturn503() =
        runTest {
            // Given
            enqueue(503, """{"detail":"First failure"}""")
            enqueue(503, """{"detail":"Second failure"}""")
            enqueue(200, "unexpected third response")
            val sink = CountingSink()

            // When
            val failure = expect<ProblemException> { client.download("/export/archive", sink) }

            // Then
            assertEquals(503, failure.problem.status)
            assertEquals("Second failure", failure.problem.detail)
            assertEquals(0L, sink.bytesWritten)
            assertEquals(2, server.requestCount)
        }

    @Test
    fun should_surfaceTheProblemDetail_when_theDownloadIsForbidden() =
        runTest {
            // Given
            enqueue(403, """{"detail":"Export is forbidden"}""")
            val sink = CountingSink()

            // When
            val failure = expect<ProblemException> { client.download("/export/archive", sink) }

            // Then
            assertEquals(403, failure.problem.status)
            assertEquals("Export is forbidden", failure.problem.detail)
            assertEquals(0L, sink.bytesWritten)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_stream64MiBInSmallWrites_when_theServerSendsALargeBody() =
        runTest {
            // Given
            val total = 64L * 1024 * 1024
            val chunk = ByteArray(8 * 1024)
            val output = CountingSink()
            val body =
                object : MockResponseBody {
                    override val contentLength = total

                    override fun writeTo(sink: BufferedSink) {
                        sink.write(chunk).flush()
                        // A client that buffers the entire response never receives the rest of this body.
                        check(output.firstWrite.await(5, TimeUnit.SECONDS))
                        repeat((total / chunk.size).toInt() - 1) { sink.write(chunk) }
                    }
                }
            server.enqueue(MockResponse.Builder().body(body).build())

            // When
            client.download("/export/archive", output)

            // Then
            assertEquals(total, output.bytesWritten)
            assertTrue(output.largestWrite in 1..(8 * 1024))
        }

    @Test
    fun should_propagateIOException_when_theConnectionClosesPartwayThroughTheBody() =
        runTest {
            // Given
            val content = "x".repeat(32 * 1024)
            server.enqueue(
                MockResponse
                    .Builder()
                    .body(content)
                    .onResponseBody(SocketEffect.CloseSocket())
                    .build(),
            )
            val sink = CountingSink()

            // When
            expect<IOException> { client.download("/export/archive", sink) }

            // Then
            assertTrue(sink.bytesWritten in 1L until content.length.toLong())
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_sendTheImportPartsAndParseJson_when_theUploadSucceeds() =
        runTest {
            // Given
            enqueue(200, """{"rowCount":1}""")

            // When
            val result = client.upload("/import/sessions", importParts())

            // Then
            val request = takeRequest()
            assertEquals("Bearer old", request.headers["Authorization"])
            assertImportParts(request)
            assertEquals(buildJsonObject { put("rowCount", 1) }, result)
        }

    @Test
    fun should_reopenAndResendTheFile_when_theFirstUploadReturns401() =
        runTest {
            // Given
            enqueue(401, "{}")
            enqueueRefresh()
            enqueue(200, """{"rowCount":1}""")
            var opens = 0
            val parts = importParts { opens++ }

            // When
            val result = client.upload("/import/sessions", parts)

            // Then
            val first = takeRequest()
            assertEquals("Bearer old", first.headers["Authorization"])
            assertEquals("/api/v1/auth/refresh", takeRequest().target)
            val second = takeRequest()
            assertEquals("Bearer new", second.headers["Authorization"])
            assertImportParts(first)
            assertImportParts(second)
            assertEquals(2, opens)
            assertEquals(3, server.requestCount)
            assertEquals(buildJsonObject { put("rowCount", 1) }, result)
        }

    @Test
    fun should_surface503WithoutResending_when_theServerAsksForAnImmediateRetry() =
        runTest {
            // Given
            enqueue(503, """{"detail":"Import unavailable"}""", retryAfter = "0")
            enqueue(200, "{}")

            // When
            val failure = expect<ProblemException> { client.upload("/import/sessions", importParts()) }

            // Then
            assertEquals(503, failure.problem.status)
            assertEquals("Import unavailable", failure.problem.detail)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_clearTheSession_when_theUploadRefreshIsRefused() =
        runTest {
            // Given
            enqueue(401, "{}")
            enqueue(400, "{}")

            // When
            expect<SessionExpiredException> { client.upload("/import/sessions", importParts()) }

            // Then
            assertNull(tokens.read())
            assertEquals(2, server.requestCount)
        }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("expected ${T::class.simpleName}")
        error("unreachable")
    }

    private fun enqueue(
        code: Int,
        body: String,
        retryAfter: String? = null,
    ) {
        val reply = MockResponse.Builder().code(code).body(body)
        retryAfter?.let { reply.addHeader("Retry-After", it) }
        server.enqueue(reply.build())
    }

    private fun enqueueRefresh() = enqueue(200, """{"accessToken":"new","refreshToken":"refresh-2"}""")

    private fun takeRequest() = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))

    private fun importParts(onOpen: () -> Unit = {}): List<UploadPart> =
        listOf(
            UploadPart.File("file", "sessions.csv", "text/csv") {
                onOpen()
                CSV.toByteArray().inputStream()
            },
            UploadPart.Text("timeZone", "Europe/Istanbul"),
        )

    private fun assertImportParts(request: RecordedRequest) {
        assertEquals("POST", request.method)
        assertEquals("/api/v1/import/sessions", request.target)
        val type = checkNotNull(request.headers["Content-Type"])
        assertTrue(type.startsWith("multipart/form-data; boundary="))
        val boundary = type.substringAfter("boundary=")
        val expected =
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"sessions.csv\"\r\n" +
                "Content-Type: text/csv\r\n\r\n" +
                "$CSV\r\n" +
                "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"timeZone\"\r\n\r\n" +
                "Europe/Istanbul\r\n" +
                "--$boundary--\r\n"
        assertArrayEquals(expected.toByteArray(), checkNotNull(request.body).toByteArray())
    }

    private class CountingSink : OutputStream() {
        val firstWrite = CountDownLatch(1)
        var bytesWritten = 0L
            private set
        var largestWrite = 0
            private set

        override fun write(value: Int) = record(1)

        override fun write(
            bytes: ByteArray,
            offset: Int,
            length: Int,
        ) = record(length)

        private fun record(length: Int) {
            bytesWritten += length
            largestWrite = maxOf(largestWrite, length)
            firstWrite.countDown()
        }
    }

    private companion object {
        const val CSV = "exercise,reps\nSquat,5\n"
    }
}
