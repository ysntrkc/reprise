package com.reprise.app.stats

import androidx.lifecycle.SavedStateHandle
import com.reprise.core.api.Problem
import com.reprise.core.api.ProblemException
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.PersonalRecordResponse.RecordType
import com.reprise.core.api.model.ProgressionPoint
import com.reprise.core.api.model.ProgressionResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.stats.DEFAULT_RANGE
import com.reprise.core.stats.RangePreset
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.StatsView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class StatsExerciseViewModelTest {
    private val now = Instant.parse("2026-11-22T23:30:00Z")
    private val cache = StatsCache { now }
    private val online = MutableStateFlow(true)
    private val unsynced = MutableStateFlow(0)
    private val requests = mutableListOf<Triple<Metric, String?, String?>>()
    private val record = PersonalRecordResponse(ID, "Bench press", RecordType.MAX_WEIGHT, 90.0, "kg", "2026-11-17", ID)
    private val records =
        listOf(record, record.copy(recordType = RecordType.EST_1_RM), record.copy(recordType = RecordType.MAX_REPS))
    private val points = listOf(ProgressionPoint("2026-09-05", 80.0, ID), ProgressionPoint("2026-11-17", 90.0, OTHER))
    private val threeMonths = StatsRange.Preset(RangePreset.THREE_MONTHS)

    private fun model(
        id: String = ID,
        saved: SavedStateHandle = SavedStateHandle(),
        loadRecords: suspend (String) -> List<PersonalRecordResponse> = { records },
        loadProgression: suspend (String, Metric, String?, String?) -> ProgressionResponse = { exercise, metric, _, _ ->
            series(exercise, metric)
        },
    ) = StatsExerciseViewModel(
        id,
        saved,
        cache,
        online,
        unsynced,
        loadRecords,
        loadProgression = { exercise, metric, from, to ->
            requests += Triple(metric, from, to)
            loadProgression(exercise, metric, from, to)
        },
        clock = { now },
        zone = ZoneId.of("Pacific/Auckland"),
    )

    private fun series(
        exercise: String = ID,
        metric: Metric = Metric.EST_ONE_REP_MAX,
        data: List<ProgressionPoint> = points,
    ) = ProgressionResponse(exercise, "Bench press", metric, "kg", data)

    private fun TestScope.watch(model: StatsExerciseViewModel) =
        backgroundScope.launch { model.observe() }.also { runCurrent() }

    @Test
    fun should_offerOnlyProvenMetricsAndFallback_when_savedParamsAreInvalid() =
        runTest {
            // Given
            val saved =
                SavedStateHandle(
                    mapOf(
                        "range" to "custom",
                        "from" to "2026-11-30",
                        "to" to "2026-09-01",
                        "metric" to "DURATION",
                    ),
                )
            val model = model(saved = saved)

            // When
            watch(model)

            // Then
            val state = model.state.value
            assertEquals(listOf(Metric.EST_ONE_REP_MAX, Metric.TOP_SET_WEIGHT), state.offered)
            assertEquals(Metric.EST_ONE_REP_MAX, state.metric)
            assertEquals(DEFAULT_RANGE, state.range)
            assertEquals(listOf(Triple(Metric.EST_ONE_REP_MAX, null, null)), requests)
        }

    @Test
    fun should_useDeviceDayAndStoreOnlyNonDefaultParams_when_controlsChange() =
        runTest {
            // Given
            val saved = SavedStateHandle(mapOf("metric" to Metric.TOP_SET_WEIGHT.value, "range" to "3m"))
            val model = model(saved = saved)
            watch(model)

            // When
            model.setRange(StatsRange.Custom("2026-09-01", "2026-09-30"))
            runCurrent()
            assertEquals("custom", saved.get<String>("range"))
            assertEquals("2026-09-01", saved.get<String>("from"))
            assertEquals("2026-09-30", saved.get<String>("to"))
            model.setMetric(Metric.EST_ONE_REP_MAX)
            model.setRange(DEFAULT_RANGE)
            runCurrent()

            // Then
            assertEquals(
                listOf(
                    Triple(Metric.TOP_SET_WEIGHT, "2026-08-23", "2026-11-23"),
                    Triple(Metric.TOP_SET_WEIGHT, "2026-09-01", "2026-09-30"),
                    Triple(Metric.EST_ONE_REP_MAX, null, null),
                ),
                requests,
            )
            assertTrue(saved.keys().intersect(setOf("range", "from", "to", "metric")).isEmpty())
        }

    @Test
    fun should_dimThePreviousChartOnlyForTheSameExercise_when_theRangeChanges() =
        runTest {
            // Given
            val pending = CompletableDeferred<ProgressionResponse>()
            val model =
                model { _, _, from, _ ->
                    if (from == null) series() else pending.await()
                }
            watch(model)
            model.select(0)

            // When
            model.setRange(threeMonths)
            runCurrent()
            val otherRecords = records.map { it.copy(exerciseId = OTHER, exerciseName = "Squat") }
            val other = model(id = OTHER, loadRecords = { otherRecords }) { _, _, _, _ -> pending.await() }
            watch(other)

            // Then
            assertEquals(StatsView.Ready(series(), true, null, false), model.state.value.progression)
            assertEquals(1, model.state.value.selectedIndex)
            assertEquals(StatsView.Loading, other.state.value.progression)
            pending.complete(series(data = emptyList()))
            runCurrent()
            assertEquals(StatsView.Ready(series(data = emptyList()), false, null, false), model.state.value.progression)
            assertNull(model.state.value.selectedIndex)
        }

    @Test
    fun should_resetSelectionForANewMetricAndKeepItOnReturn_when_observationRestarts() =
        runTest {
            // Given
            val model = model()
            val observing = watch(model)
            model.select(0)

            // When
            model.setMetric(Metric.TOP_SET_WEIGHT)
            runCurrent()
            assertEquals(1, model.state.value.selectedIndex)
            model.select(0)
            observing.cancel()
            watch(model)

            // Then
            assertEquals(Metric.TOP_SET_WEIGHT, model.state.value.metric)
            assertEquals(0, model.state.value.selectedIndex)
        }

    @Test
    fun should_skipTheRequest_when_theIdIsNotAUuid() =
        runTest {
            // Given / When
            val model = model(id = "bench", loadRecords = { error("Unexpected records request") })
            watch(model)

            // Then
            assertEquals(StatsView.NotFound, model.state.value.records)
            assertTrue(requests.isEmpty())
        }

    @Test
    fun should_showNotFound_when_eitherEndpointReturns404() =
        runTest {
            // Given
            val missing = ProblemException(Problem(404, title = "Not found", detail = "Exercise not found"))
            val records404 = model(loadRecords = { throw missing })
            val progression404 = model { _, _, _, _ -> throw missing }

            // When
            watch(records404)
            watch(progression404)

            // Then
            assertEquals(StatsView.NotFound, records404.state.value.records)
            assertEquals(StatsView.NotFound, progression404.state.value.progression)
        }

    @Test
    fun should_skipProgression_when_noRecordOffersAMetric() =
        runTest {
            // Given
            val noHistory = model(loadRecords = { emptyList() })
            val reps = listOf(record.copy(recordType = RecordType.MAX_REPS))
            val repsOnly = model(id = OTHER, loadRecords = { reps.map { it.copy(exerciseId = OTHER) } })

            // When
            watch(noHistory)
            watch(repsOnly)

            // Then
            assertEquals(
                StatsView.Ready(emptyList<PersonalRecordResponse>(), false, null, false),
                noHistory.state.value.records,
            )
            assertTrue(
                repsOnly.state.value.offered
                    .isEmpty(),
            )
            assertTrue(requests.isEmpty())
        }

    @Test
    fun should_showAnExactCachedAnswerAndNoPlaceholder_when_offline() =
        runTest {
            // Given
            cache.put(StatsCache.recordsKey(ID), records)
            val key = StatsCache.progressionKey(ID, Metric.EST_ONE_REP_MAX)
            cache.put(key, series())
            online.value = false
            val model = model(loadRecords = { error("Unexpected records request") })
            watch(model)
            val since = now.toEpochMilliseconds()
            assertEquals(StatsView.Ready(records, false, since, false), model.state.value.records)
            assertEquals(StatsView.Ready(series(), false, since, false), model.state.value.progression)

            // When
            model.setRange(threeMonths)
            runCurrent()

            // Then
            assertEquals(StatsView.NeedsConnection, model.state.value.progression)
            assertTrue(requests.isEmpty())
        }

    @Test
    fun should_keepAStaleExactAnswerWithRetry_when_refreshFails() =
        runTest {
            // Given
            cache.put(StatsCache.recordsKey(ID), records)
            cache.put(StatsCache.progressionKey(ID, Metric.EST_ONE_REP_MAX), series())
            val model = model { _, _, _, _ -> error("Refresh failed") }

            // When
            watch(model)

            // Then
            assertEquals(
                StatsView.Ready(series(), false, now.toEpochMilliseconds(), true),
                model.state.value.progression,
            )
        }

    private companion object {
        const val ID = "00000000-0000-7000-8000-000000000001"
        const val OTHER = "00000000-0000-7000-8000-000000000002"
    }
}
