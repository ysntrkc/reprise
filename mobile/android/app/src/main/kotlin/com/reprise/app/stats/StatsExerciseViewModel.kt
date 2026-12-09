package com.reprise.app.stats

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.reprise.core.api.ProblemException
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.ProgressionResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.parseIsoDate
import com.reprise.core.stats.DEFAULT_RANGE
import com.reprise.core.stats.FetchStatus
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.offeredMetrics
import com.reprise.core.stats.queryBounds
import com.reprise.core.stats.rangeFromParams
import com.reprise.core.stats.resolveMetric
import com.reprise.core.stats.validateCustomRange
import com.reprise.core.stats.writeRange
import com.reprise.core.todayIn
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

internal data class StatsExerciseState(
    val range: StatsRange = DEFAULT_RANGE,
    val requestedMetric: String? = null,
    val records: StatsView<List<PersonalRecordResponse>> = StatsView.Loading,
    val progression: StatsView<ProgressionResponse> = StatsView.Loading,
    val selectedSessionId: String? = null,
) {
    val recordList = (records as? StatsView.Ready)?.data.orEmpty()
    val offered = offeredMetrics(recordList)
    val metric = resolveMetric(requestedMetric, offered)
    val points = (progression as? StatsView.Ready)?.data?.points.orEmpty()
    val selectedIndex: Int?
        get() =
            points.indexOfFirst { it.sessionId == selectedSessionId }.takeIf { it >= 0 }
                ?: points.indices.lastOrNull()
}

internal class StatsExerciseViewModel(
    exerciseId: String,
    private val savedState: SavedStateHandle,
    private val cache: StatsCache,
    online: Flow<Boolean>,
    val unsynced: Flow<Int>,
    private val loadRecords: suspend (String) -> List<PersonalRecordResponse>,
    private val loadProgression: suspend (String, Metric, String?, String?) -> ProgressionResponse,
    private val clock: () -> Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private val id = exerciseId.lowercase().takeIf(UUID_PATTERN::matches)
    private val recordKey = id?.let { StatsCache.recordsKey(it) }
    private val retries = MutableStateFlow(0)
    private val refreshes =
        combine(online.distinctUntilChanged(), cache.sessionSyncs, retries) { connected, _, _ -> connected }
    private var lastProgressionKey: String? = null
    private var lastMetric: Metric? = null
    private val view =
        MutableStateFlow(
            StatsExerciseState(
                range =
                    rangeFromParams(
                        RANGE_KEYS
                            .mapNotNull { key ->
                                savedState.get<String>(key)?.let { key to it }
                            }.toMap(),
                    ),
                requestedMetric = savedState[METRIC],
                records =
                    if (recordKey ==
                        null
                    ) {
                        StatsView.NotFound
                    } else {
                        snapshot(cache.get(recordKey), FetchStatus.FETCHING)
                    },
            ),
        )
    val state = view.asStateFlow()

    /** Cancel requests when this navigation entry is covered, while keeping its controls and selection. */
    suspend fun observe() {
        val exercise = id ?: return
        val key = checkNotNull(recordKey)
        coroutineScope {
            launch {
                refreshes.collectLatest { connected ->
                    cache.read(
                        key,
                        connected,
                        publish = { next -> view.update { it.copy(records = next) } },
                        mapError = ::exerciseReadError,
                    ) {
                        loadRecords(exercise).also { records ->
                            if (records.any {
                                    !it.canRenderOnBoard() || it.exerciseId != exercise ||
                                        it.sessionId == null
                                }
                            ) {
                                throw SerializationException("Incomplete exercise record")
                            }
                        }
                    }
                }
            }
            val controls = state.map { it.range to it.metric }.distinctUntilChanged()
            combine(controls, refreshes) { (range, metric), connected -> Triple(range, metric, connected) }
                .collectLatest { (range, metric, connected) ->
                    if (metric == null) {
                        view.update { it.copy(progression = StatsView.Loading) }
                    } else {
                        observeProgression(exercise, range, metric, connected)
                    }
                }
        }
    }

    fun setRange(range: StatsRange) {
        if (range == view.value.range ||
            (range is StatsRange.Custom && validateCustomRange(range.from, range.to) != null)
        ) {
            return
        }
        val params = writeRange(emptyMap(), range)
        RANGE_KEYS.forEach { key -> save(key, params[key]) }
        view.update { it.copy(range = range, selectedSessionId = null) }
    }

    fun setMetric(metric: Metric) {
        val current = view.value
        if (metric !in current.offered) return
        val requested = metric.takeUnless { it == current.offered.first() }?.value
        save(METRIC, requested)
        val selection = current.selectedSessionId.takeIf { metric == current.metric }
        view.update { it.copy(requestedMetric = requested, selectedSessionId = selection) }
    }

    fun select(index: Int) {
        view.update { state ->
            state.points
                .getOrNull(index)
                ?.sessionId
                ?.let { state.copy(selectedSessionId = it) } ?: state
        }
    }

    fun retry() {
        retries.update { it + 1 }
    }

    private fun save(
        key: String,
        value: String?,
    ) {
        if (value == null) savedState.remove<String>(key) else savedState[key] = value
    }

    private suspend fun observeProgression(
        exercise: String,
        range: StatsRange,
        metric: Metric,
        connected: Boolean,
    ) {
        if (metric != lastMetric) {
            lastMetric = metric
            view.update { it.copy(selectedSessionId = null) }
        }
        val (from, to) = queryBounds(range, todayIn(clock().toJavaInstant(), zone))
        val key = StatsCache.progressionKey(exercise, metric, from, to)
        val previous = lastProgressionKey?.takeUnless { it == key }?.let { cache.get<ProgressionResponse>(it) }
        cache.read(
            key,
            connected,
            placeholder = previous,
            publish = { next ->
                view.update { it.copy(progression = next) }
                if (cache.get<ProgressionResponse>(key) != null) lastProgressionKey = key
            },
            mapError = ::exerciseReadError,
        ) {
            loadProgression(exercise, metric, from, to).also { response ->
                if (response.exerciseId != exercise || response.metric != metric || !response.canRender()) {
                    throw SerializationException("Incomplete exercise progression")
                }
            }
        }
    }

    private companion object {
        val UUID_PATTERN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val RANGE_KEYS = listOf("range", "from", "to")
        const val METRIC = "metric"
    }
}

private fun <T : Any> exerciseReadError(
    failure: Exception,
    held: StatsCache.Entry<T>?,
): StatsView<T> =
    snapshot(
        held.takeUnless {
            failure is ProblemException && failure.problem.status == 404
        },
        FetchStatus.IDLE,
        failure,
    )

private fun ProgressionResponse.canRender(): Boolean =
    unit != null && trend?.let { it.totalChange == null } != true &&
        points?.all { it.date?.let(::parseIsoDate) != null && it.value?.isFinite() == true && it.sessionId != null } ==
        true
