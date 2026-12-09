package com.reprise.app.stats

import com.reprise.core.api.Problem
import com.reprise.core.api.ProblemException
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.stats.StatsView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class StatsViewModelTest {
    private val online = MutableStateFlow(true)
    private val count = MutableStateFlow(0)
    private val cache = StatsCache { Instant.fromEpochMilliseconds(10) }
    private val key = StatsCache.recordsKey()
    private val record =
        PersonalRecordResponse(
            exerciseName = "Bench press",
            recordType = PersonalRecordResponse.RecordType.MAX_WEIGHT,
            value = 90.0,
            unit = "kg",
            achievedOn = "2026-11-17",
        )
    private val held = listOf(record.copy(exerciseId = "held"))
    private val fresh = listOf(record.copy(exerciseId = "fresh"))

    private fun TestScope.open(load: suspend () -> List<PersonalRecordResponse>): StatsViewModel =
        StatsViewModel(cache, online, count, load).also { model -> backgroundScope.launch { model.observe() } }

    @Test
    fun should_showHeldThenRefresh_when_theScreenOpens() =
        runTest {
            // Given
            cache.put(key, held)
            val answer = CompletableDeferred<List<PersonalRecordResponse>>()

            // When
            val model = open { answer.await() }
            runCurrent()

            // Then
            assertEquals(StatsView.Ready(held, true, null, false), model.state.value)
            answer.complete(fresh)
            runCurrent()
            assertEquals(StatsView.Ready(fresh, false, null, false), model.state.value)
            assertEquals(fresh, cache.get<List<PersonalRecordResponse>>(key)?.value)
        }

    @Test
    fun should_waitOfflineAndLoadOnReconnect_when_nothingIsHeld() =
        runTest {
            // Given
            online.value = false
            var calls = 0
            val answer = CompletableDeferred<List<PersonalRecordResponse>>()

            // When
            val model =
                open {
                    calls++
                    answer.await()
                }
            runCurrent()

            // Then
            assertEquals(StatsView.NeedsConnection, model.state.value)
            assertEquals(0, calls)
            online.value = true
            runCurrent()
            assertEquals(StatsView.Loading, model.state.value)
            answer.complete(emptyList())
            runCurrent()
            assertEquals(StatsView.Ready(emptyList<PersonalRecordResponse>(), false, null, false), model.state.value)
            assertEquals(1, calls)
        }

    @Test
    fun should_showTheCacheTimeWithoutFetching_when_offlineWithAHeldAnswer() =
        runTest {
            // Given
            cache.put(key, held)
            online.value = false
            var calls = 0

            // When
            val model =
                open {
                    calls++
                    fresh
                }
            runCurrent()

            // Then
            assertEquals(StatsView.Ready(held, false, 10, false), model.state.value)
            assertEquals(0, calls)
        }

    @Test
    fun should_keepHeldDataAndRetry_when_refreshFails() =
        runTest {
            // Given
            cache.put(key, held)
            var calls = 0

            // When
            val model =
                open {
                    if (calls++ == 0) throw IOException()
                    fresh
                }
            runCurrent()

            // Then
            assertEquals(StatsView.Ready(held, false, 10, true), model.state.value)
            model.retry()
            runCurrent()
            assertEquals(StatsView.Ready(fresh, false, null, false), model.state.value)
        }

    @Test
    fun should_mapInitialFailuresAndRetry_when_noDataIsHeld() =
        runTest {
            // Given
            val results =
                listOf(
                    IOException() to StatsView.Failed("Couldn't reach Reprise."),
                    SerializationException() to StatsView.Failed("Reprise sent stats this version can't read."),
                    ProblemException(Problem(status = 404, title = "Not found", detail = "Missing")) to
                        StatsView.NotFound,
                )
            val failures = results.map { it.first }.iterator()

            // When
            val model =
                open {
                    if (failures.hasNext()) throw failures.next()
                    fresh
                }
            runCurrent()

            // Then
            results.forEach { (_, expected) ->
                assertEquals(expected, model.state.value)
                model.retry()
                runCurrent()
            }
            assertEquals(StatsView.Ready(fresh, false, null, false), model.state.value)
        }

    @Test
    fun should_reportUnreadableStatsAndLeaveTheCacheEmpty_when_aRecordIsIncomplete() =
        runTest {
            // Given / When
            val model = open { listOf(record) }
            runCurrent()

            // Then
            assertEquals(StatsView.Failed("Reprise sent stats this version can't read."), model.state.value)
            assertEquals(null, cache.get<List<PersonalRecordResponse>>(key))
        }

    @Test
    fun should_refetchOnce_when_theSessionOutboxDrains() =
        runTest {
            // Given
            backgroundScope.launch { cache.watchSessionOutbox(count) }
            var calls = 0
            val model = open { if (calls++ == 0) held else fresh }
            runCurrent()

            // When
            count.value = 1
            runCurrent()
            assertEquals(1, calls)
            count.value = 0
            runCurrent()

            // Then
            assertEquals(2, calls)
            assertEquals(StatsView.Ready(fresh, false, null, false), model.state.value)
        }

    @Test
    fun should_discardAnAnswer_when_signOutClearsTheCacheDuringTheRequest() =
        runTest {
            // Given
            val answer = CompletableDeferred<List<PersonalRecordResponse>>()
            open { answer.await() }
            runCurrent()

            // When
            cache.dropAll()
            answer.complete(fresh)
            runCurrent()

            // Then
            assertEquals(null, cache.get<List<PersonalRecordResponse>>(key))
        }
}
