package com.reprise.app.measurement

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.app.stats.StatsCache
import com.reprise.core.measurement.MeasurementDraft
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.measurement.measurementDraftFromControls
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class MeasurementApiTest {
    private val server = MockWebServer()
    private val online = MutableStateFlow(true)
    private val cache = StatsCache()
    private val api = MeasurementApi(ApiClient(server.url("/api/v1").toString(), MemoryTokenStore()), online, cache)
    private val draft = MeasurementDraft(DAY, mapOf(MeasurementField.WEIGHT to 80.0))

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun should_followTheReturnedCursor_when_listingMeasurements() =
        runTest {
            // Given
            reply("""{"items":[{"id":"first"}],"hasMore":true,"nextCursor":"a+/="}""")
            reply("""{"items":[{"id":"older"}],"hasMore":false}""")

            // When
            val first = api.list(from = DAY, limit = 50)
            val older = api.list(from = DAY, cursor = first.nextCursor, limit = 50)

            // Then
            assertEquals("first", first.items?.single()?.id)
            assertEquals(true, first.hasMore)
            assertEquals("older", older.items?.single()?.id)
            assertEquals(false, older.hasMore)
            assertRequest("GET", "$ROUTE?from=$DAY&limit=50")
            assertRequest("GET", "$ROUTE?from=$DAY&cursor=a%2B%2F%3D&limit=50")
        }

    @Test
    fun should_requestTheIdDayAndFieldRoutes_when_readingMeasurements() =
        runTest {
            // Given
            reply("""{"id":"m/1","version":7,"futureField":true}""")
            reply("""{"items":[{"id":"m/1"}]}""")
            reply("""{"items":[]}""")
            reply("""{"field":"waistCm","points":[]}""")

            // When
            val one = api.get("m/1")
            val on = api.on(DAY)
            val missing = api.on(DAY)
            val series = api.series(MeasurementField.WAIST, from = DAY, to = DAY)

            // Then
            assertEquals(7, one.version)
            assertEquals(one.id, on?.id)
            assertNull(missing)
            assertEquals("waistCm", series.field)
            assertRequest("GET", "$ROUTE/m%2F1")
            repeat(2) { assertRequest("GET", "$ROUTE?from=$DAY&to=$DAY&limit=1") }
            assertRequest("GET", "$ROUTE/series?field=waistCm&from=$DAY&to=$DAY")
        }

    @Test
    fun should_sendTheSharedDraftAndOriginalVersion_when_creatingAndReplacing() =
        runTest {
            // Given
            val contract = File(System.getProperty("reprise.contract.dir"), "measurement-writes.json")
            val case =
                Json
                    .parseToJsonElement(contract.readText())
                    .jsonObject
                    .getValue("measurementDraftFromControls")
                    .jsonArray
                    .single()
                    .jsonObject
            val controls = case.getValue("controls").jsonObject
            val values =
                controls
                    .getValue("values")
                    .jsonObject
                    .mapKeys { (key, _) ->
                        MeasurementField.entries.single { it.key == key }
                    }.mapValues { (_, value) -> value.jsonPrimitive.content }
            val draft =
                measurementDraftFromControls(
                    controls.getValue("measuredOn").jsonPrimitive.content,
                    values,
                    controls.getValue("note").jsonPrimitive.content,
                    WeightUnit.KG,
                )
            val expected = case.getValue("expected").jsonObject
            reply("""{"id":"new","version":0}""", status = 201)
            reply("""{"id":"existing","version":8}""")
            holdAnswers()

            // When
            val created = api.create(draft)

            // Then
            assertEquals("new", created.id)
            val posted = assertRequest("POST", ROUTE)
            val createBody = Json.parseToJsonElement(posted.body.readUtf8()).jsonObject
            assertEquals(7, UUID.fromString(createBody.getValue("id").jsonPrimitive.content).version())
            assertBody(expected, JsonObject(createBody - "id"))
            assertOnlyStatsHeld()

            // Given
            holdAnswers()

            // When
            val updated = api.update("existing", 7, draft)

            // Then
            assertEquals(8, updated.version)
            val put = assertRequest("PUT", "$ROUTE/existing", version = "7")
            assertBody(expected, Json.parseToJsonElement(put.body.readUtf8()).jsonObject)
            assertOnlyStatsHeld()
        }

    @Test
    fun should_sendTheOriginalVersionAndInvalidateMeasurements_when_deleting() =
        runTest {
            // Given
            reply("", status = 204)
            holdAnswers()

            // When
            api.delete("existing", 7)

            // Then
            assertEquals(0L, assertRequest("DELETE", "$ROUTE/existing", version = "7").bodySize)
            assertOnlyStatsHeld()
        }

    @Test
    fun should_preserveTheConflictAndKeepHeldAnswers_when_theVersionIsStale() =
        runTest {
            // Given
            reply(
                """{"code":"VERSION_CONFLICT","detail":"Measurement has changed","serverVersion":8}""",
                status = 409,
            )
            holdAnswers()

            // When
            val failure =
                runCatching { api.update("existing", 7, draft) }.exceptionOrNull() as ProblemException

            // Then
            assertEquals(409, failure.problem.status)
            assertEquals("VERSION_CONFLICT", failure.problem.code)
            assertEquals("Measurement has changed", failure.problem.detail)
            assertRequest("PUT", "$ROUTE/existing", version = "7")
            assertNotNull(cache.get<String>(StatsCache.MEASUREMENT_LIST_KEY))
        }

    @Test
    fun should_preserveTheDuplicateProblem_when_theDayAlreadyHasAMeasurement() =
        runTest {
            // Given
            val detail = "A measurement already exists for that date"
            reply("""{"code":"DUPLICATE_RESOURCE","detail":"$detail"}""", status = 409)

            // When
            val failure = runCatching { api.create(draft) }.exceptionOrNull() as ProblemException

            // Then
            assertEquals(409, failure.problem.status)
            assertEquals("DUPLICATE_RESOURCE", failure.problem.code)
            assertEquals(detail, failure.problem.detail)
            assertRequest("POST", ROUTE)
        }

    @Test
    fun should_refuseReadsAndWritesWithoutSendingAnyRequests_when_offline() =
        runTest {
            // Given
            online.value = false
            repeat(7) { reply("{}") }
            val reads: List<suspend () -> Unit> =
                listOf({ api.list() }, { api.get("m1") }, { api.on(DAY) }, { api.series(MeasurementField.WEIGHT) })
            val writes: List<suspend () -> Unit> =
                listOf({ api.create(draft) }, { api.update("m1", 7, draft) }, { api.delete("m1", 7) })

            // When
            val readFailures = reads.map { runCatching { it() }.exceptionOrNull() as OfflineException }
            val writeFailures = writes.map { runCatching { it() }.exceptionOrNull() as OfflineException }

            // Then
            assertEquals(List(4) { "Measurements need a connection" }, readFailures.map { it.message })
            assertEquals(List(3) { "Measurement changes need a connection" }, writeFailures.map { it.message })
            assertEquals(0, server.requestCount)
        }

    private fun holdAnswers() {
        cache.put(StatsCache.recordsKey(), "stats")
        cache.put(StatsCache.MEASUREMENT_LIST_KEY, "measurements")
        cache.put(StatsCache.measurementSeriesKey(MeasurementField.WEIGHT), "series")
    }

    private fun assertOnlyStatsHeld() {
        assertNotNull(cache.get<String>(StatsCache.recordsKey()))
        assertNull(cache.get<String>(StatsCache.MEASUREMENT_LIST_KEY))
        assertNull(cache.get<String>(StatsCache.measurementSeriesKey(MeasurementField.WEIGHT)))
    }

    private fun assertBody(
        expected: JsonObject,
        actual: JsonObject,
    ) {
        assertEquals(expected.keys, actual.keys)
        for ((key, value) in expected) {
            val number = value.jsonPrimitive.content.toDoubleOrNull()
            if (!value.jsonPrimitive.isString && number != null) {
                assertEquals(
                    number,
                    actual
                        .getValue(key)
                        .jsonPrimitive.content
                        .toDouble(),
                    0.0,
                )
            } else {
                assertEquals(value, actual[key])
            }
        }
    }

    private fun reply(
        body: String,
        status: Int = 200,
    ) = server.enqueue(MockResponse().setResponseCode(status).setBody(body))

    private fun assertRequest(
        method: String,
        path: String,
        version: String? = null,
    ) = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)).also {
        assertEquals(method, it.method)
        assertEquals("/api/v1$path", it.path)
        assertEquals(version, it.getHeader("If-Match"))
    }

    private companion object {
        const val DAY = "2026-09-22"
        const val ROUTE = "/body-measurements"
    }
}
