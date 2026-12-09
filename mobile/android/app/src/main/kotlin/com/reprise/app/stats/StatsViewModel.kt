package com.reprise.app.stats

import androidx.lifecycle.ViewModel
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.stats.FetchStatus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerializationException

internal class StatsViewModel(
    private val cache: StatsCache,
    private val online: Flow<Boolean>,
    val unsynced: Flow<Int>,
    private val load: suspend () -> List<PersonalRecordResponse>,
) : ViewModel() {
    private val key = StatsCache.recordsKey()
    private val retries = MutableStateFlow(0)
    private val view = MutableStateFlow(snapshot(cache.get<List<PersonalRecordResponse>>(key), FetchStatus.FETCHING))
    val state = view.asStateFlow()

    /** Collected while the Stats destination is visible. */
    suspend fun observe() {
        combine(online.distinctUntilChanged(), cache.sessionSyncs, retries) { connected, _, _ -> connected }
            .collectLatest { connected ->
                cache.read(key, connected, publish = { view.value = it }) {
                    load().also { records ->
                        currentCoroutineContext().ensureActive()
                        if (records.any { !it.canRenderOnBoard() }) {
                            throw SerializationException("Incomplete personal record")
                        }
                    }
                }
            }
    }

    fun retry() {
        retries.update { it + 1 }
    }
}

internal fun PersonalRecordResponse.canRenderOnBoard(): Boolean =
    exerciseId != null && exerciseName != null && achievedOn != null &&
        recordType != null && value != null && unit != null
