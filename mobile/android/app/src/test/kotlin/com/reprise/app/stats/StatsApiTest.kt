package com.reprise.app.stats

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.ProgressionResponse.Metric
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test

class StatsApiTest {
    private val online = MutableStateFlow(true)
    private val requests = ArrayDeque<Request>()
    private val answers = ArrayDeque<Pair<Int, String>>()
    private val http =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests.addLast(request)
                val (status, body) = answers.removeFirst()
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("Test response")
                    .body(body.toResponseBody())
                    .build()
            }.build()
    private val api = StatsApi(ApiClient("https://reprise.test/api/v1", MemoryTokenStore(), http), online)

    @Test
    fun should_sendExerciseOnlyWhenGiven_when_readingRecords() =
        runTest {
            // Given
            repeat(2) { reply("""{"items":[{"exerciseId":"e/1","futureField":true}]}""") }

            // When
            val all = api.records()
            val exercise = api.records("e/1")

            // Then
            assertEquals("e/1", all.single().exerciseId)
            assertEquals(all, exercise)
            assertEquals(
                listOf("/analytics/personal-records", "/analytics/personal-records?exerciseId=e%2F1"),
                List(2) { requestPath() },
            )
        }

    @Test
    fun should_sendTheMetricAndOnlyProvidedBounds_when_readingProgression() =
        runTest {
            // Given
            repeat(2) { reply("""{"metric":"TOP_SET_WEIGHT","points":[]}""") }

            // When
            val bounded = api.progression("e1", Metric.TOP_SET_WEIGHT, from = DAY, to = DAY)
            val open = api.progression("e1", Metric.TOP_SET_WEIGHT, to = DAY)

            // Then
            assertEquals(Metric.TOP_SET_WEIGHT, bounded.metric)
            assertEquals(bounded, open)
            val route = "/analytics/progression?exerciseId=e1&metric=TOP_SET_WEIGHT"
            assertEquals(listOf("$route&from=$DAY&to=$DAY", "$route&to=$DAY"), List(2) { requestPath() })
        }

    @Test
    fun should_keepTheProblem_when_theExerciseIsUnknown() =
        runTest {
            // Given
            reply("""{"code":"NOT_FOUND","detail":"Exercise not found"}""", status = 404)

            // When
            val failure =
                runCatching {
                    api.progression(
                        "missing",
                        Metric.DURATION,
                    )
                }.exceptionOrNull() as ProblemException

            // Then
            assertEquals(404, failure.problem.status)
            assertEquals("Exercise not found", failure.problem.detail)
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false
            reply("[]")
            reply("{}")

            // When
            val records = runCatching { api.records() }.exceptionOrNull() as OfflineException
            val progression =
                runCatching {
                    api.progression(
                        "e1",
                        Metric.DURATION,
                    )
                }.exceptionOrNull() as OfflineException

            // Then
            assertEquals("Stats need a connection", records.message)
            assertEquals(records.message, progression.message)
            assertEquals(0, requests.size)
        }

    private fun reply(
        body: String,
        status: Int = 200,
    ) = answers.addLast(status to body)

    private fun requestPath(): String {
        val request = requests.removeFirst()
        assertEquals("GET", request.method)
        return request.url.toString().substringAfter("/api/v1")
    }

    private companion object {
        const val DAY = "2026-09-22"
    }
}
