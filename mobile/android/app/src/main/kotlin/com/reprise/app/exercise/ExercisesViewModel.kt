package com.reprise.app.exercise

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseCriteria
import com.reprise.core.exercise.Facets
import com.reprise.core.exercise.deriveFacets
import com.reprise.core.exercise.exerciseUsage
import com.reprise.core.exercise.filterExercises
import com.reprise.core.exercise.rankExercises
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class ExercisesState(
    val criteria: ExerciseCriteria,
    val idle: Boolean,
    val exercises: List<CatalogueExercise>,
    val recent: List<CatalogueExercise>,
    val facets: Facets,
    val unreadable: Int,
)

class ExercisesViewModel(
    reads: MirrorReads,
) : ViewModel() {
    private val selection = MutableStateFlow(ExerciseCriteria())
    val criteria = selection.asStateFlow()
    private val catalogue = reads.exercises().map { it to deriveFacets(it.items, NAME_ORDER) }
    private val usage = reads.sessions().map { exerciseUsage(it.entries) }

    val state =
        combine(catalogue, usage, criteria) { (mirror, facets), usage, filters ->
            val idle = filters.copy(q = filters.q.trim { it.isWhitespace() || it == '\uFEFF' }) == ExerciseCriteria()
            val filtered = filterExercises(mirror.items, filters, NAME_ORDER)
            val recent =
                if (idle) {
                    val byId = mirror.items.associateBy { it.id }
                    usage.ids.take(5).mapNotNull(byId::get)
                } else {
                    emptyList()
                }
            ExercisesState(
                filters,
                idle,
                rankExercises(filtered, filters.q, usage.sessions, NAME_ORDER),
                recent,
                facets,
                mirror.unreadable,
            )
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setCriteria(value: ExerciseCriteria) {
        selection.value = value
    }
}
