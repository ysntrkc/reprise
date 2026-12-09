package com.reprise.app.tools

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.api.ProblemException
import com.reprise.app.settings.OfflineException
import com.reprise.app.stats.StatsCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

/** The cache holds list responses only. Creation responses belong to the destination view model. */
internal class AccountToolsViewModel<T : Any, Created : Any>(
    online: Flow<Boolean>,
    private val cache: StatsCache,
    private val key: String,
    private val list: suspend () -> List<T>,
    private val delete: suspend (String) -> Unit,
) : ViewModel() {
    private val generation = cache.generation(key)
    private val requests = Mutex()
    private var mutation: Job? = null

    var items by mutableStateOf(cache.get<List<T>>(key)?.value)
        private set
    var connected by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var created by mutableStateOf<Created?>(null)
        private set

    init {
        viewModelScope.launch {
            online.collectLatest { connectedNow ->
                connected = connectedNow
                if (connectedNow) requests.withLock { refresh() }
            }
        }
    }

    fun create(send: suspend () -> Created) {
        if (created != null) return
        change("Could not create.") {
            val result = send()
            coroutineContext.ensureActive()
            if (cache.isCurrent(key, generation)) created = result
        }
    }

    fun revoke(
        id: String,
        item: T,
    ) = change("Could not revoke.") {
        delete(id)
        coroutineContext.ensureActive()
        items?.minus(item)?.let { remaining -> publish(remaining) }
    }

    fun dismissCreated() {
        created = null
    }

    fun leave() {
        mutation?.cancel()
        dismissCreated()
    }

    override fun onCleared() {
        dismissCreated()
    }

    private fun change(
        fallback: String,
        send: suspend () -> Unit,
    ) {
        if (!connected || busy || !cache.isCurrent(key, generation)) return
        busy = true
        error = null
        mutation =
            viewModelScope.launch {
                try {
                    requests.withLock {
                        send()
                        if (connected) refresh()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.detail(fallback)
                } finally {
                    busy = false
                }
            }
    }

    private suspend fun refresh() {
        if (!cache.isCurrent(key, generation)) return
        try {
            val result = list()
            coroutineContext.ensureActive()
            publish(result)
            error = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.detail("Could not load the list.")
        }
    }

    private fun publish(result: List<T>) {
        if (cache.putIfCurrent(key, generation, result) != null) items = result
    }
}

private fun Exception.detail(fallback: String): String? =
    when (this) {
        is ProblemException -> problem.detail
        is OfflineException -> null
        else -> fallback
    }
