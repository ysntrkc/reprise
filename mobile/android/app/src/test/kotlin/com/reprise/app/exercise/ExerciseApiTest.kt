package com.reprise.app.exercise

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.core.exercise.ExerciseDraft
import com.reprise.core.session.LoggingKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class ExerciseApiTest {
    private val server = MockWebServer()
    private val online = MutableStateFlow(true)
    private var pulls = 0
    private val api =
        ExerciseApi(ApiClient(server.url("/api/v1").toString(), MemoryTokenStore()), online) { pulls++ }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun should_postContractBodiesAndPull_when_creatingExercises() =
        runTest {
            // Given
            val cases = cases("createBody")

            for (case in cases) {
                server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))

                // When
                api.create(ID, Json.decodeFromJsonElement(ExerciseDraft.serializer(), case.getValue("draft")))

                // Then
                val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals("/api/v1/exercises", request.path)
                assertEquals(
                    case.getValue("expected").jsonObject + ("id" to JsonPrimitive(ID)),
                    Json.parseToJsonElement(request.body.readUtf8()).jsonObject,
                )
            }
            assertEquals(cases.size, pulls)
        }

    @Test
    fun should_patchContractBodiesAndPull_when_updatingExercises() =
        runTest {
            // Given
            val cases = cases("updateBody")

            for (case in cases) {
                server.enqueue(MockResponse().setBody("{}"))

                // When
                api.update(ID, Json.decodeFromJsonElement(ExerciseDraft.serializer(), case.getValue("draft")), 7)

                // Then
                val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
                assertEquals("PATCH", request.method)
                assertEquals("/api/v1/exercises/$ID", request.path)
                assertEquals("7", request.getHeader("If-Match"))
                assertEquals(case.getValue("expected"), Json.parseToJsonElement(request.body.readUtf8()))
            }
            assertEquals(cases.size, pulls)
        }

    @Test
    fun should_sendIfMatchAndPull_when_deletingAnExercise() =
        runTest {
            // Given
            server.enqueue(MockResponse().setResponseCode(204))

            // When
            api.delete(ID, 9)

            // Then
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("DELETE", request.method)
            assertEquals("/api/v1/exercises/$ID", request.path)
            assertEquals("9", request.getHeader("If-Match"))
            assertEquals(0L, request.bodySize)
            assertEquals(1, pulls)
        }

    @Test
    fun should_surfaceTheProblemWithoutPulling_when_theVersionIsStale() =
        runTest {
            // Given
            val draft = ExerciseDraft("Sled", LoggingKind.STRENGTH)
            val problem = """{"detail":"Exercise changed.","serverVersion":8}"""
            server.enqueue(MockResponse().setResponseCode(409).setBody(problem))

            // When
            val failure = runCatching { api.update(ID, draft, 7) }.exceptionOrNull()

            // Then
            assertTrue(failure is ProblemException)
            assertEquals(409, (failure as ProblemException).problem.status)
            assertEquals("Exercise changed.", failure.message)
            assertEquals("7", checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).getHeader("If-Match"))
            assertEquals(0, pulls)
        }

    @Test
    fun should_refuseEveryWriteWithoutSendingARequest_when_offline() =
        runTest {
            // Given
            online.value = false
            val draft = ExerciseDraft("Sled", LoggingKind.STRENGTH)
            val writes: List<suspend () -> Unit> =
                listOf(
                    { api.create(ID, draft) },
                    { api.update(ID, draft, 7) },
                    { api.delete(ID, 7) },
                )
            repeat(writes.size) { server.enqueue(MockResponse().setResponseCode(500)) }

            // When
            val failures = writes.map { runCatching { it() }.exceptionOrNull() }

            // Then
            for (failure in failures) {
                assertTrue(failure is OfflineException)
                assertEquals("Exercise changes need a connection", failure?.message)
            }
            assertEquals(0, server.requestCount)
            assertEquals(0, pulls)
        }

    private fun cases(operation: String) =
        File(System.getProperty("reprise.contract.dir"), "exercise-writes.json")
            .readText()
            .let(Json::parseToJsonElement)
            .jsonObject
            .getValue(operation)
            .jsonArray
            .map { it.jsonObject }

    private companion object {
        const val ID = "019a60af-d9d4-7cf1-b650-556471474aae"
    }
}
