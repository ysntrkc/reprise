package com.reprise.app.exercise

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.ui.Overline
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseCriteria
import com.reprise.core.exercise.Facets

private enum class FilterSheet { MUSCLE, MORE }

@Composable
fun ExercisesScreen(
    viewModel: ExercisesViewModel,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    belowTopBar: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val filters by viewModel.criteria.collectAsStateWithLifecycle()
    var sheet by rememberSaveable { mutableStateOf<FilterSheet?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Exercises", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            FilledTonalButton(onClick = onNew, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.padding(end = 4.dp))
                Text("New")
            }
        }
        belowTopBar()
        LibrarySearch(filters.q) { viewModel.setCriteria(filters.copy(q = it)) }
        val list = state
        if (list == null) {
            Text("Loading…", Modifier.padding(16.dp))
        } else {
            val set = viewModel::setCriteria
            LibraryFilters(filters, list.facets, set) { sheet = it }
            ExerciseList(list, onOpen) { set(ExerciseCriteria()) }
            sheet?.let { active ->
                LibraryFilterSheet(active, filters, list.facets, set) { sheet = null }
            }
        }
    }
}

@Composable
private fun LibrarySearch(
    query: String,
    onQuery: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text("Search exercises") },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        singleLine = true,
        shape = CircleShape,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainerHigh,
                unfocusedContainerColor = colors.surfaceContainerHigh,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        modifier =
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics {
                contentDescription = "Search exercises"
            },
    )
}

@Composable
private fun LibraryFilters(
    filters: ExerciseCriteria,
    facets: Facets,
    set: (ExerciseCriteria) -> Unit,
    show: (FilterSheet) -> Unit,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryChip("Mine", filters.ownedOnly, { set(filters.copy(ownedOnly = !filters.ownedOnly)) })
        facets.equipment.forEach { equipment ->
            LibraryChip(equipment, filters.equipment == equipment, {
                set(filters.copy(equipment = equipment.takeUnless { it == filters.equipment }))
            })
        }
        LibraryChip(filters.muscle ?: "Muscle", filters.muscle != null, { show(FilterSheet.MUSCLE) }, dropdown = true)
        LibraryChip(
            "More",
            filters.category != null || filters.level != null,
            { show(FilterSheet.MORE) },
            dropdown = true,
        )
    }
}

@Composable
private fun ExerciseList(
    state: ExercisesState,
    onOpen: (String) -> Unit,
    onClear: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        if (state.recent.isNotEmpty()) {
            item {
                Overline("Recently used", Modifier.padding(start = 16.dp, top = 8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.recent.forEach { exercise ->
                        OutlinedButton(
                            onClick = { onOpen(exercise.id) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(exercise.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
        item {
            val count = state.exercises.size
            val title = if (state.idle) "All exercises" else "$count ${if (count == 1) "match" else "matches"}"
            Overline(title, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
            if (state.unreadable > 0) {
                val noun = if (state.unreadable == 1) "exercise" else "exercises"
                Text("${state.unreadable} $noun could not be read.", Modifier.padding(horizontal = 16.dp))
            }
        }
        if (state.exercises.isEmpty()) {
            item {
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("No exercises match.")
                    TextButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear filters") }
                }
            }
        }
        items(state.exercises, key = { it.id }) { exercise ->
            ExerciseRow(exercise) { onOpen(exercise.id) }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun ExerciseRow(
    exercise: CatalogueExercise,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(exercise.name, style = MaterialTheme.typography.titleMedium)
            val facts = listOfNotNull(exercise.equipment, exercise.primaryMuscles.firstOrNull())
            if (facts.isNotEmpty()) {
                Text(
                    facts.joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (exercise.ownerId != null) ExerciseTag("Mine", mine = true)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryFilterSheet(
    sheet: FilterSheet,
    filters: ExerciseCriteria,
    facets: Facets,
    set: (ExerciseCriteria) -> Unit,
    close: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val title = if (sheet == FilterSheet.MUSCLE) "Muscle" else "More filters"
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            when (sheet) {
                FilterSheet.MUSCLE -> {
                    MuscleChoices(facets.muscles, filters.muscle) { muscle ->
                        set(filters.copy(muscle = muscle))
                        close()
                    }
                }

                FilterSheet.MORE -> {
                    ChoiceChips("Category", facets.categories, filters.category) { set(filters.copy(category = it)) }
                    ChoiceChips("Level", facets.levels, filters.level) { set(filters.copy(level = it)) }
                    Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Show exercises")
                    }
                }
            }
        }
    }
}

@Composable
private fun MuscleChoices(
    options: List<String>,
    selected: String?,
    onPick: (String?) -> Unit,
) = Column(Modifier.selectableGroup()) {
    (listOf(null) + options).forEach { muscle ->
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectable(muscle == selected, role = Role.RadioButton, onClick = { onPick(muscle) }),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = muscle == selected, onClick = null)
            Text(muscle ?: "Any")
        }
    }
}

@Composable
private fun ChoiceChips(
    label: String,
    options: List<String>,
    selected: String?,
    onPick: (String?) -> Unit,
) {
    Overline(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(null) + options).forEach { value ->
            LibraryChip(value ?: "Any", value == selected, { onPick(value) }, checkmark = true)
        }
    }
}

@Composable
private fun LibraryChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    dropdown: Boolean = false,
    checkmark: Boolean = false,
) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(text) },
    leadingIcon = if (checkmark && selected) ({ Icon(Icons.Rounded.Check, null) }) else null,
    trailingIcon = if (dropdown) ({ Icon(Icons.Rounded.ArrowDropDown, null) }) else null,
    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
)
