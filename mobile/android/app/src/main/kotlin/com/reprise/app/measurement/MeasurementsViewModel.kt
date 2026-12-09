package com.reprise.app.measurement

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.stats.StatsCache
import com.reprise.app.stats.read
import com.reprise.app.stats.snapshot
import com.reprise.core.api.ProblemException
import com.reprise.core.api.model.BodyMeasurementResponse
import com.reprise.core.api.model.CursorPageBodyMeasurementResponse
import com.reprise.core.api.model.MeasurementSeriesResponse
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.parseIsoDate
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.FetchStatus
import com.reprise.core.stats.StatsView
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import java.io.IOException

private val LIST_KEY = StatsCache.MEASUREMENT_LIST_KEY

internal data class MeasurementPages(
    val items: List<BodyMeasurementResponse> = emptyList(),
    val cursor: String? = null,
    val count: Int = 0,
)

internal data class MeasurementTrend(
    val unit: String,
    val points: List<ChartPoint>,
    val unreadable: Int,
)

internal class MeasurementsViewModel(
    private val api: MeasurementApi,
    private val cache: StatsCache,
    private val online: Flow<Boolean>,
) : ViewModel() {
    private val refreshes = MutableStateFlow(0)
    private val nextPage = MutableSharedFlow<ListRead>(extraBufferCapacity = 1)
    private var loadedPageCount = cache.get<MeasurementPages>(LIST_KEY)?.value?.count ?: 1

    private val connection = MutableStateFlow(false)
    val connected = connection.asStateFlow()
    private val selectedField = MutableStateFlow(MeasurementField.WEIGHT)
    val field = selectedField.asStateFlow()
    private val listView = MutableStateFlow(snapshot(cache.get<MeasurementPages>(LIST_KEY), FetchStatus.FETCHING))
    val list = listView.asStateFlow()
    private val trendView = MutableStateFlow(initialTrend(field.value))
    val trend = trendView.asStateFlow()

    var editor by mutableStateOf<MeasurementEditor?>(null)
        private set

    suspend fun observe() =
        coroutineScope {
            val refresh = combine(online.distinctUntilChanged(), refreshes) { connected, _ -> connected }
            launch {
                merge(
                    refresh.map { connected ->
                        connection.value = connected
                        ListRead(connected)
                    },
                    nextPage,
                ).collectLatest { request ->
                    readList(request)
                }
            }
            combine(refresh, field, ::Pair).collectLatest { (connected, field) ->
                val key = StatsCache.measurementSeriesKey(field)
                cache.read(key, connected, publish = { trendView.value = it }, mapError = ::measurementReadError) {
                    api.series(field).toTrend(field)
                }
            }
        }

    fun retry() {
        refreshes.update { it + 1 }
    }

    fun selectField(field: MeasurementField) {
        if (field == selectedField.value) return
        trendView.value = initialTrend(field)
        selectedField.value = field
    }

    fun loadMore() {
        val ready = list.value as? StatsView.Ready ?: return
        if (connected.value && !ready.refreshing && ready.data.cursor != null) {
            nextPage.tryEmit(ListRead(connected = true, append = true))
        }
    }

    fun openEditor(
        row: BodyMeasurementResponse?,
        today: String,
    ) {
        editor =
            MeasurementEditor(api, row, today) {
                editor = null
                retry()
            }
    }

    fun closeEditor() {
        if (editor?.busy != true) editor = null
    }

    fun save(unit: WeightUnit) {
        viewModelScope.launch { editor?.save(connected.value, unit) }
    }

    fun delete() {
        viewModelScope.launch { editor?.delete(connected.value) }
    }

    private fun initialTrend(field: MeasurementField) =
        snapshot(cache.get<MeasurementTrend>(StatsCache.measurementSeriesKey(field)), FetchStatus.FETCHING)

    private suspend fun readList(request: ListRead) {
        cache.read(LIST_KEY, request.connected, publish = { listView.value = it }, mapError = ::measurementReadError) {
            val held = cache.get<MeasurementPages>(LIST_KEY)?.value
            val pages =
                if (request.append && held?.cursor != null) {
                    held.append(api.list(cursor = held.cursor))
                } else {
                    refreshPages()
                }
            pages.also { loadedPageCount = it.count }
        }
    }

    private suspend fun refreshPages(): MeasurementPages {
        var pages = MeasurementPages().append(api.list())
        while (pages.count < loadedPageCount) {
            val cursor = pages.cursor ?: break
            pages = pages.append(api.list(cursor = cursor))
        }
        return pages
    }

    private data class ListRead(
        val connected: Boolean,
        val append: Boolean = false,
    )
}

private fun <T : Any> measurementReadError(
    failure: Exception,
    held: StatsCache.Entry<T>?,
): StatsView<T> {
    val error = if (failure is ProblemException && failure.problem.status in 500..599) IOException(failure) else failure
    return snapshot(held, FetchStatus.IDLE, error)
}

private fun MeasurementPages.append(page: CursorPageBodyMeasurementResponse): MeasurementPages {
    val rows = page.items?.map { it.requireComplete() } ?: throw SerializationException("Missing measurements")
    val hasMore = page.hasMore ?: throw SerializationException("Missing measurement page status")
    val next = if (hasMore) page.nextCursor ?: throw SerializationException("Missing measurement cursor") else null
    if (hasMore && next == cursor) throw SerializationException("Repeated measurement cursor")
    return MeasurementPages((items + rows).distinctBy { it.id }, next, count + 1)
}

private fun MeasurementSeriesResponse.toTrend(field: MeasurementField): MeasurementTrend {
    val series = points
    if (this.field != field.key || unit != field.unit || series == null) {
        throw SerializationException("Incomplete measurement trend")
    }
    val chart =
        series.mapNotNull { point ->
            val date = point.date?.takeIf { parseIsoDate(it) != null }
            val value = point.value?.takeIf { it.isFinite() }
            if (date == null || value == null) null else ChartPoint(date, value)
        }
    return MeasurementTrend(field.unit, chart, series.size - chart.size)
}
