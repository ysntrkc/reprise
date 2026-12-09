package com.reprise.app.exercise

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.LastTime
import com.reprise.core.exercise.lastTimeFor
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ExerciseDetailState(
    val exercise: CatalogueExercise?,
    val last: LastTime?,
    val place: String?,
    val unit: WeightUnit,
)

class ExerciseDetailViewModel(
    id: String,
    reads: MirrorReads,
    unit: Flow<WeightUnit>,
    private val remove: suspend (String, Int) -> Unit,
) : ViewModel() {
    private val exercise = reads.exercises().map { rows -> rows.items.firstOrNull { it.id == id } }
    private val lastTime = reads.sessions().map { lastTimeFor(it.entries, id) }

    val state =
        combine(exercise, lastTime, reads.places(includeArchived = true), unit) { row, last, places, weightUnit ->
            ExerciseDetailState(row, last, places.firstOrNull { it.id == last?.placeId }?.name, weightUnit)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var deleting by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun delete(
        version: Int,
        onDeleted: () -> Unit,
    ) {
        val exercise = state.value?.exercise ?: return
        if (deleting || exercise.ownerId == null) return
        deleting = true
        error = null
        viewModelScope.launch {
            try {
                remove(exercise.id, version)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "The exercise could not be deleted."
                deleting = false
                return@launch
            }
            onDeleted()
        }
    }
}
