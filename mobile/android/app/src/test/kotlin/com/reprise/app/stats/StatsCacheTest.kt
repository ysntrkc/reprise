package com.reprise.app.stats

import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.measurement.MeasurementField
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class StatsCacheTest {
    private val fetchedAt = Instant.parse("2026-11-22T10:30:00Z")
    private val cache = StatsCache { fetchedAt }

    @Test
    fun should_keepTheOriginalAnswerAndFetchTime_when_aScreenReturns() {
        // Given
        val records = listOf(PersonalRecordResponse(exerciseId = "e1"))
        val key = StatsCache.recordsKey()

        // When
        cache.put(key, records)
        val reopened = cache.get<List<PersonalRecordResponse>>(key)

        // Then
        assertEquals(records, reopened?.value)
        assertEquals(fetchedAt, reopened?.fetchedAt)
    }

    @Test
    fun should_useThePwaKeys_when_addressingAnswers() {
        // Given
        val day = "2026-09-22"

        // When
        val keys =
            listOf(
                StatsCache.recordsKey(),
                StatsCache.recordsKey("e1"),
                StatsCache.progressionKey("e1", Metric.DURATION, day, null),
                StatsCache.MEASUREMENT_LIST_KEY,
                StatsCache.measurementSeriesKey(MeasurementField.WEIGHT, null, day),
            )

        // Then
        assertEquals(
            listOf(
                "stats/records/all",
                "stats/records/e1",
                "stats/progression/e1/DURATION/2026-09-22/",
                "measurements/list/50",
                "measurements/series/weightKg//2026-09-22",
            ),
            keys,
        )
    }

    @Test
    fun should_keepHeldStats_when_theFirstOutboxCountIsZero() =
        runTest {
            // Given
            cache.put(StatsCache.recordsKey(), "held")

            // When
            watch(MutableStateFlow(0))

            // Then
            assertNotNull(cache.get<String>(StatsCache.recordsKey()))
        }

    @Test
    fun should_dropOnlyStats_when_theLastSessionLeavesTheOutbox() =
        runTest {
            // Given
            cache.put(StatsCache.recordsKey(), "held stats")
            cache.put(StatsCache.MEASUREMENT_LIST_KEY, "held measurements")
            val count = MutableStateFlow(2)
            watch(count)

            // When
            count.value = 1
            runCurrent()

            // Then
            assertNotNull(cache.get<String>(StatsCache.recordsKey()))

            // When
            count.value = 0
            runCurrent()

            // Then
            assertNull(cache.get<String>(StatsCache.recordsKey()))
            assertNotNull(cache.get<String>(StatsCache.MEASUREMENT_LIST_KEY))
        }

    @Test
    fun should_rejectLateAnswersOnlyForInvalidatedKeys_when_entriesAreDropped() {
        // Given
        val progression = StatsCache.progressionKey("e1", Metric.DURATION)
        val measurements = StatsCache.MEASUREMENT_LIST_KEY
        val oldProgression = cache.generation(progression)
        val oldMeasurements = cache.generation(measurements)

        // When
        cache.dropByPrefix("stats/")

        // Then
        assertNull(cache.putIfCurrent(progression, oldProgression, "old progression"))
        assertNotNull(cache.putIfCurrent(measurements, oldMeasurements, "measurements"))
        val newProgression = cache.generation(progression)
        assertNotNull(cache.putIfCurrent(progression, newProgression, "new progression"))
        cache.dropAll()
        assertNull(cache.putIfCurrent(progression, newProgression, "late progression"))
        assertNull(cache.putIfCurrent(measurements, oldMeasurements, "late measurements"))
    }

    private fun TestScope.watch(count: MutableStateFlow<Int>) {
        backgroundScope.launch { cache.watchSessionOutbox(count) }
        runCurrent()
    }
}
