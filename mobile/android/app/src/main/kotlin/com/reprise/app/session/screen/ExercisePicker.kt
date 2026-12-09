package com.reprise.app.session.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.app.ui.Overline
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseCriteria
import com.reprise.core.exercise.ExerciseUsage
import com.reprise.core.exercise.filterExercises
import com.reprise.core.exercise.rankExercises
import com.reprise.core.exercise.swapSuggestions
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.SessionExercise
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The server's cap on a custom exercise name. */
const val MAX_CUSTOM_NAME = 160
private const val RECENT_COUNT = 10
private const val SHOWN_MAX = 50

/** What the picker lists. [total] is set when a blank search was cut to fifty. */
data class PickerLists(
    /** Adding with nothing typed or chosen: Recent and a prompt in place of results. */
    val prompt: Boolean,
    val recent: List<CatalogueExercise>,
    val suggestions: List<CatalogueExercise>,
    val all: List<CatalogueExercise>,
    val total: Int?,
    /** The trimmed text "Add “…” by name" offers, when it fits a name. */
    val byName: String?,
)

/** Port of `ExercisePickerSheet`'s lists. [swapping] is the exercise being swapped; null adds. */
fun pickerLists(
    catalogue: List<CatalogueExercise>,
    usage: ExerciseUsage,
    query: String,
    equipment: String?,
    swapping: SessionExercise?,
): PickerLists {
    val results = filterExercises(catalogue, ExerciseCriteria(q = query, equipment = equipment), NAME_ORDER)
    val trimmed = query.trim()
    val browsing = trimmed.isEmpty() && equipment == null
    val currentId = swapping?.exerciseId
    val current = results.firstOrNull { it.id == currentId }
    // Swapping with nothing typed: the same first muscle only, suggestions on top.
    val firstMuscle = if (swapping != null && browsing) current?.primaryMuscles?.firstOrNull() else null
    val suggestions = if (swapping != null && browsing) swapSuggestions(current, results, NAME_ORDER) else emptyList()
    val suggested = suggestions.map { it.id }.toSet()
    val matches =
        rankExercises(results, query, usage.sessions, NAME_ORDER).filter { e ->
            e.id != currentId && (firstMuscle == null || firstMuscle in e.primaryMuscles)
        }
    val all = matches.filter { it.id !in suggested }
    val capped = trimmed.isEmpty() && matches.size > SHOWN_MAX
    val prompt = swapping == null && browsing
    val byId = catalogue.associateBy { it.id }
    return PickerLists(
        prompt = prompt,
        recent = if (prompt) usage.ids.take(RECENT_COUNT).mapNotNull(byId::get) else emptyList(),
        suggestions = suggestions,
        all = if (capped) all.take(SHOWN_MAX - suggestions.size) else all,
        total = matches.size.takeIf { capped },
        byName = trimmed.takeIf { it.isNotEmpty() && it.length <= MAX_CUSTOM_NAME },
    )
}

/** The equipment chips; the frame shows the first five, the PWA's row scrolls on to Body only. */
private val EQUIPMENT =
    listOf(
        "All" to null,
        "Barbell" to "barbell",
        "Dumbbell" to "dumbbell",
        "Cable" to "cable",
        "Machine" to "machine",
        "Body only" to "body only",
    )

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

/** Frame 16: swap [swapping] (named [swappingName]) for another exercise, or add one when it is null. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerSheet(
    catalogue: Collection<CatalogueExercise>,
    usage: ExerciseUsage,
    swapping: SessionExercise?,
    swappingName: String,
    onPick: (ExerciseChoice) -> Unit,
    onClose: () -> Unit,
    title: String = if (swapping != null) "Swap $swappingName" else "Add exercise",
) {
    var query by remember { mutableStateOf("") }
    var equipment by remember { mutableStateOf<String?>(null) }
    val all = remember(catalogue) { catalogue.toList() }
    val lists = remember(all, usage, query, equipment, swapping) { pickerLists(all, usage, query, equipment, swapping) }
    val pick = { choice: ExerciseChoice ->
        onPick(choice)
        onClose()
    }
    val pickRow = { e: CatalogueExercise -> pick(ExerciseChoice.Catalogue(e.id, e.name, e.defaultKind)) }
    val done = { e: CatalogueExercise -> usage.sessions[e.id]?.let { PickTrailing("Done $it×", null) } }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp),
            modifier = Modifier.fillMaxHeight(),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                    TextButton(onClick = onClose) { Text("Close") }
                }
            }
            swapping?.let { item { SwapNote(swapNote(it, swappingName)) } }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search exercises") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                ) {
                    EQUIPMENT.forEach { (label, value) ->
                        FilterChip(
                            selected = equipment == value,
                            onClick = { equipment = value },
                            label = { Text(label) },
                        )
                    }
                }
            }
            if (lists.prompt) {
                section("Recent", "r", lists.recent, pickRow) { e ->
                    usage.lastDone[e.id]?.let { day ->
                        val shown = DAY_MONTH.format(LocalDate.parse(day))
                        PickTrailing(shown, "last done $shown")
                    }
                }
                item { Hint("Type a name or pick equipment") }
            } else {
                section("Same muscles, other equipment", "s", lists.suggestions, pickRow, done)
                item { Overline("All exercises", Modifier.padding(top = 16.dp, bottom = 4.dp)) }
                if (lists.all.isEmpty()) item { Hint("No exercises match.") }
                items(lists.all, key = { "a-${it.id}" }) { e -> PickRow(e, done(e)) { pickRow(e) } }
                lists.total?.let { item { Hint("Showing 50 of $it. Type to narrow.") } }
            }
            lists.byName?.let { name ->
                item {
                    OutlinedButton(
                        onClick = { pick(ExerciseChoice.Custom(name)) },
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text("Add “$name” by name") }
                }
            }
        }
    }
}

private data class PickTrailing(
    val text: String,
    val spoken: String?,
)

/** A labelled run of rows; nothing at all when [rows] is empty. */
private fun LazyListScope.section(
    title: String,
    keyPrefix: String,
    rows: List<CatalogueExercise>,
    onPick: (CatalogueExercise) -> Unit,
    trailing: (CatalogueExercise) -> PickTrailing?,
) {
    if (rows.isEmpty()) return
    item { Overline(title, Modifier.padding(top = 16.dp, bottom = 4.dp)) }
    items(rows, key = { "$keyPrefix-${it.id}" }) { e -> PickRow(e, trailing(e)) { onPick(e) } }
}

@Composable
private fun SwapNote(text: String) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Icon(
            Icons.Outlined.Info,
            null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
private fun Hint(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp),
    )

@Composable
private fun PickRow(
    e: CatalogueExercise,
    trailing: PickTrailing?,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(
                        role = Role.Button,
                        onClick = onClick,
                    ).heightIn(min = 56.dp)
                    .padding(vertical = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.titleMedium)
                val facts =
                    listOfNotNull(
                        e.equipment,
                        e.primaryMuscles.joinToString(", ").ifEmpty { null },
                    ).joinToString(" · ")
                if (facts.isNotEmpty()) {
                    Text(
                        facts,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            trailing?.let { t ->
                Text(
                    t.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier =
                        t.spoken?.let { spoken -> Modifier.semantics { contentDescription = spoken } } ?: Modifier,
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}
