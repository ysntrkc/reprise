package com.reprise.app.session.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.reprise.app.session.screen.DayPicker
import com.reprise.app.session.screen.PickerSheet
import com.reprise.app.ui.Overline
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.ExerciseFilter
import com.reprise.core.session.SessionCriteria
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val FIELD_DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.UK)

private enum class Sheet { FILTER, EXERCISE }

private fun FilterKind.icon(): ImageVector =
    when (this) {
        FilterKind.PLACE -> Icons.Rounded.LocationOn
        FilterKind.ROUTINE -> Icons.AutoMirrored.Rounded.List
        FilterKind.EXERCISE -> Icons.Rounded.FitnessCenter
        FilterKind.FROM, FilterKind.TO -> Icons.Rounded.CalendarToday
    }

/** Frame 20: every session on this phone by week, with the filter sheet (frame 21). */
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onOpen: (String) -> Unit,
    belowTopBar: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val criteria by viewModel.criteria.collectAsState()
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 8.dp),
        ) {
            Text("History", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { sheet = Sheet.FILTER }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.FilterList, null, modifier = Modifier.size(20.dp))
                Text("Filter", modifier = Modifier.padding(start = 6.dp))
            }
        }
        val s = state ?: return@Column
        belowTopBar()
        Chips(s.chips, viewModel::filter)
        if (s.unreadable > 0) {
            val noun = if (s.unreadable == 1) "session" else "sessions"
            Text(
                "${s.unreadable} $noun could not be read.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier =
                    Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (s.weeks.isEmpty()) {
            Text(
                if (s.filtering) "No sessions match these filters." else "No sessions yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        Weeks(s.weeks, onOpen)
        when (sheet) {
            Sheet.FILTER -> {
                FilterSheet(s, criteria, viewModel::filter, { sheet = Sheet.EXERCISE }) { sheet = null }
            }

            Sheet.EXERCISE -> {
                PickerSheet(
                    catalogue = s.catalogue,
                    usage = s.usage,
                    swapping = null,
                    swappingName = "",
                    onPick = { viewModel.filter(criteria.copy(exercise = it.filter())) },
                    onClose = { sheet = Sheet.FILTER },
                    title = "Exercise",
                )
            }

            null -> {
                Unit
            }
        }
    }
}

private fun ExerciseChoice.filter(): ExerciseFilter =
    when (this) {
        is ExerciseChoice.Catalogue -> ExerciseFilter.Catalogue(exerciseId)
        is ExerciseChoice.Custom -> ExerciseFilter.Custom(customName)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(
    chips: List<FilterChipModel>,
    onFilter: (SessionCriteria) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    ) {
        chips.forEach { chip ->
            InputChip(
                selected = true,
                onClick = { onFilter(chip.clear) },
                label = { Text(chip.label) },
                leadingIcon = { Icon(chip.kind.icon(), null, modifier = Modifier.size(18.dp)) },
                trailingIcon = { Icon(Icons.Rounded.Close, null, modifier = Modifier.size(18.dp)) },
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "Remove filter: ${chip.label}" },
            )
        }
    }
}

@Composable
private fun Weeks(
    weeks: List<WeekRow>,
    onOpen: (String) -> Unit,
) = LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    weeks.forEach { week ->
        item(key = "w-${week.start}") {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
            ) {
                Overline(week.label, Modifier.weight(1f).semantics { heading() })
                Text(
                    week.totals,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(week.rows, key = { it.id }) { row -> SessionRow(row) { onOpen(row.id) } }
    }
    item { Box(Modifier.height(24.dp)) }
}

@Composable
private fun SessionRow(
    row: HistoryRow,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = "Open session", onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(row.weekday, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(row.day, style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium)
                if (row.open) {
                    Text(
                        "In progress",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onTertiaryContainer,
                        modifier =
                            Modifier
                                .background(colors.tertiaryContainer, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (row.facts.isNotEmpty()) {
                Text(row.facts, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (row.exercises.isNotEmpty()) {
                Text(
                    row.exercises,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            row.tonnage?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(row.sets, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
    }
}

/** A read-only field that opens something when tapped: the routine menu, the picker, a date. */
@Composable
private fun TapField(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    onTap: () -> Unit,
) {
    val taps = remember { MutableInteractionSource() }
    LaunchedEffect(taps) { taps.interactions.collect { if (it is PressInteraction.Release) onTap() } }
    OutlinedTextField(
        value = value,
        onValueChange = {},
        readOnly = true,
        label = { Text(label) },
        placeholder = placeholder?.let { text -> @Composable { Text(text) } },
        trailingIcon = { Icon(icon, null) },
        singleLine = true,
        interactionSource = taps,
        modifier = modifier.fillMaxWidth(),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    s: HistoryState,
    criteria: SessionCriteria,
    onFilter: (SessionCriteria) -> Unit,
    onExercise: () -> Unit,
    onClose: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<FilterKind?>(null) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier =
                Modifier
                    .verticalScroll(
                        rememberScrollState(),
                    ).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(
                "Filter sessions",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Place", style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf(null to "Any") + s.places).forEach { (id, name) ->
                        val on = criteria.placeId == id
                        val check: @Composable () -> Unit = { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                        FilterChip(
                            selected = on,
                            onClick = { onFilter(criteria.copy(placeId = id)) },
                            label = { Text(name) },
                            leadingIcon = if (on) check else null,
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            Box {
                TapField("Routine", s.routineLabel ?: "Any routine", Icons.Rounded.ArrowDropDown) { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    (listOf<Pair<String?, String>>(null to "Any routine") + s.routines).forEach { (id, name) ->
                        DropdownMenuItem(text = { Text(name) }, onClick = {
                            menu = false
                            onFilter(criteria.copy(routineId = id))
                        })
                    }
                }
            }
            TapField("Exercise", s.exerciseLabel ?: "Any exercise", Icons.Rounded.Search, onTap = onExercise)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(FilterKind.FROM to criteria.from, FilterKind.TO to criteria.to).forEach { (kind, day) ->
                    TapField(
                        if (kind == FilterKind.FROM) "From" else "To",
                        day?.let { FIELD_DAY.format(LocalDate.parse(it)) }.orEmpty(),
                        Icons.Rounded.CalendarToday,
                        placeholder = "dd/mm/yyyy",
                        modifier = Modifier.weight(1f),
                    ) { picking = kind }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onFilter(SessionCriteria()) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Clear all")
                }
                Button(onClick = onClose, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(if (s.matching == 1) "Show 1 session" else "Show ${s.matching} sessions")
                }
            }
        }
    }
    picking?.let { kind ->
        val day = if (kind == FilterKind.FROM) criteria.from else criteria.to
        DayPicker(day, day ?: s.today, onPick = {
            onFilter(if (kind == FilterKind.FROM) criteria.copy(from = it) else criteria.copy(to = it))
        }) { picking = null }
    }
}
