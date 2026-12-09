package com.reprise.app.stats

import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.stats.FetchStatus
import com.reprise.core.stats.QuerySnapshot
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.statsView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.Instant

/** App-wide, memory-only answers. Callers use the same value type whenever they use a key. */
class StatsCache(
    private val clock: () -> Instant = { Clock.System.now() },
) {
    data class Entry<T : Any>(
        val value: T,
        val fetchedAt: Instant,
    )

    private val entries = mutableMapOf<String, Entry<*>>()
    private val generations = mutableMapOf<String, Long>()
    private var nextGeneration = 0L
    private val sessionSync = MutableStateFlow(0L)
    internal val sessionSyncs = sessionSync.asStateFlow()

    @Synchronized
    internal fun generation(key: String): Long = generations.getOrPut(key) { nextGeneration++ }

    @Synchronized
    internal fun <T : Any> putIfCurrent(
        key: String,
        generation: Long,
        value: T,
    ): Entry<T>? {
        if (!isCurrent(key, generation)) return null
        return Entry(value, clock()).also { entries[key] = it }
    }

    @Synchronized
    internal fun isCurrent(
        key: String,
        generation: Long,
    ): Boolean = generations[key] == generation

    @Synchronized
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(key: String): Entry<T>? = entries[key] as Entry<T>?

    @Synchronized
    fun put(
        key: String,
        value: Any,
    ) {
        entries[key] = Entry(value, clock())
    }

    @Synchronized
    fun dropByPrefix(prefix: String) {
        entries.keys.removeAll { it.startsWith(prefix) }
        generations.keys.removeAll { it.startsWith(prefix) }
    }

    @Synchronized
    fun dropAll() {
        entries.clear()
        generations.clear()
    }

    internal suspend fun watchSessionOutbox(count: Flow<Int>) {
        var previous = 0
        count.collect { current ->
            if (previous > 0 && current == 0) sessionsSynced()
            previous = current
        }
    }

    @Synchronized
    private fun sessionsSynced() {
        dropByPrefix(STATS_PREFIX)
        sessionSync.value++
    }

    companion object {
        private const val STATS_PREFIX = "stats/"
        internal const val MEASUREMENTS_PREFIX = "measurements/"
        const val MEASUREMENT_LIST_KEY = "${MEASUREMENTS_PREFIX}list/50"

        fun recordsKey(exerciseId: String? = null): String = "${STATS_PREFIX}records/${exerciseId ?: "all"}"

        fun progressionKey(
            exerciseId: String,
            metric: Metric,
            from: String? = null,
            to: String? = null,
        ): String = "${STATS_PREFIX}progression/$exerciseId/${metric.value}/${from.orEmpty()}/${to.orEmpty()}"

        fun measurementSeriesKey(
            field: MeasurementField,
            from: String? = null,
            to: String? = null,
        ): String = "${MEASUREMENTS_PREFIX}series/${field.key}/${from.orEmpty()}/${to.orEmpty()}"
    }
}

internal suspend fun <T : Any> StatsCache.read(
    key: String,
    connected: Boolean,
    publish: (StatsView<T>) -> Unit,
    placeholder: StatsCache.Entry<T>? = null,
    mapError: (Exception, StatsCache.Entry<T>?) -> StatsView<T> = { failure, held ->
        snapshot(held, FetchStatus.IDLE, failure)
    },
    load: suspend () -> T,
) {
    val generation = generation(key)
    val held = get<T>(key)
    if (!connected) {
        publish(snapshot(held, FetchStatus.PAUSED))
        return
    }

    publish(snapshot(held ?: placeholder, FetchStatus.FETCHING, placeholder = held == null && placeholder != null))
    try {
        val value = load()
        currentCoroutineContext().ensureActive()
        putIfCurrent(key, generation, value)?.let { publish(snapshot(it, FetchStatus.IDLE)) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (!isCurrent(key, generation)) return
        publish(if (failure is OfflineException) snapshot(held, FetchStatus.PAUSED) else mapError(failure, held))
    }
}

internal fun <T : Any> snapshot(
    held: StatsCache.Entry<T>?,
    fetch: FetchStatus,
    failure: Throwable? = null,
    placeholder: Boolean = false,
) = statsView(
    QuerySnapshot(
        data = held?.value,
        isPlaceholderData = placeholder,
        fetchStatus = fetch,
        isError = failure != null,
        error = failure,
        dataUpdatedAt = held?.fetchedAt?.toEpochMilliseconds() ?: 0,
    ),
)
