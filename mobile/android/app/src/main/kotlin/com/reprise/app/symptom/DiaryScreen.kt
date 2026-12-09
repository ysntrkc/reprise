package com.reprise.app.symptom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.stats.LineChart
import com.reprise.app.stats.StatsRangeControls
import com.reprise.core.MirrorRow
import com.reprise.core.formatIsoDay
import com.reprise.core.stats.StatsRange
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.symptom.regionLabel
import com.reprise.core.text
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private enum class DiaryPicker { REGION, ISSUE }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiaryScreen(
    model: DiaryViewModel,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle(initialValue = null)
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text("Symptom diary", Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Stats")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text("Add symptom") },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                onClick = onAdd,
                modifier = Modifier.semantics { contentDescription = "Add symptom" },
            )
        },
    ) { padding ->
        state?.let { DiaryContent(it, model, Modifier.padding(padding), onEdit) }
    }
}

@Composable
private fun DiaryContent(
    state: DiaryState,
    model: DiaryViewModel,
    modifier: Modifier,
    onEdit: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showResolved by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<DiaryPicker?>(null) }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingIssueDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var repairing by rememberSaveable { mutableStateOf<Pair<String, SymptomLink>?>(null) }
    val list = rememberLazyListState()
    val issues = state.issues.open + state.issues.resolved
    val issueTitles = remember(issues) { issues.associate { it.id to it.data.text("title").orEmpty() } }
    val resolved = state.issues.resolved
    val entriesIndex =
        2 + state.issues.open.size +
            (if (resolved.isEmpty()) 0 else 1) + (if (showResolved) resolved.size else 0)

    LaunchedEffect(state.region) {
        if (state.region != null) list.scrollToItem(entriesIndex)
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(bottom = 88.dp)) {
        item(key = "open-issues") {
            Column {
                DiaryHeading("Open issues", state.issues.open.size)
                state.closeError?.let {
                    Text(
                        it,
                        Modifier.padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        items(state.issues.open, key = { "issue:${it.id}" }) { issue ->
            DiaryIssueRow(
                issue,
                resolved = false,
                onToggle = { id -> scope.launch { model.closeIssue(id) } },
                onDelete = { pendingIssueDelete = it },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
        if (resolved.isNotEmpty()) {
            item(key = "resolved-issues") {
                ResolvedIssuesButton(resolved.size, showResolved) { showResolved = !showResolved }
            }
            if (showResolved) {
                items(resolved, key = { "issue:${it.id}" }) { issue ->
                    DiaryIssueRow(
                        issue,
                        resolved = true,
                        onToggle = { id -> scope.launch { model.reopenIssue(id) } },
                        onDelete = { pendingIssueDelete = it },
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
        }
        item(key = "issue-divider") { HorizontalDivider() }
        item(key = "entries") {
            Column {
                DiaryHeading("Entries", state.entryCount)
                FlowRow(
                    Modifier.padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DiaryFilterChip("Region", state.region?.let(::regionLabel)) { picker = DiaryPicker.REGION }
                    DiaryFilterChip("Issue", state.issueId?.let { issueTitles[it] ?: "Deleted issue" }) {
                        picker = DiaryPicker.ISSUE
                    }
                }
                state.deleteError?.let {
                    Text(
                        it,
                        Modifier.padding(horizontal = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (state.region == null && state.entryCount == 0) {
                    DiaryMutedText("No symptoms recorded yet.", Modifier.padding(horizontal = 24.dp, vertical = 16.dp))
                }
            }
        }
        if (state.region != null) {
            item(key = "severity-chart") { DiaryChart(state, regionLabel(state.region), model::selectRange) }
        }
        state.groups.forEach { (day, entries) ->
            item(key = "day:$day") {
                Text(
                    formatIsoDay(day),
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            itemsIndexed(entries, key = { _, entry -> "entry:${entry.id}" }) { index, entry ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val title = entry.data.text("issueId")?.let { issueTitles[it] ?: "Deleted issue" }
                DiaryEntryRow(entry, title, onEdit, onDelete = { pendingDelete = it })
                if (entry.id in state.waitingIds) {
                    WaitingLinks(
                        model,
                        entry.id,
                        onRemove = { link -> scope.launch { model.removeLink(entry.id, link) } },
                        onChoose = { link -> repairing = entry.id to link },
                    )
                }
            }
        }
    }
    pendingDelete?.let { id ->
        val entry =
            state.groups
                .asSequence()
                .flatMap { it.second.asSequence() }
                .firstOrNull { it.id == id }
        if (entry != null) {
            DeleteSymptomDialog(entry, onKeep = { pendingDelete = null }) {
                pendingDelete = null
                scope.launch { model.deleteEntry(id) }
            }
        }
    }
    issues.firstOrNull { it.id == pendingIssueDelete }?.let { issue ->
        DiaryDeleteDialog("Delete this issue?", issue.data.text("title").orEmpty(), { pendingIssueDelete = null }) {
            pendingIssueDelete = null
            scope.launch { model.deleteIssue(issue.id) }
        }
    }
    repairing?.let { (id, link) ->
        val entry = state.groups.firstNotNullOfOrNull { (_, entries) -> entries.firstOrNull { it.id == id } }
        if (entry != null) {
            RepairPicker(link, entry, model.linkChoices, onDismiss = { repairing = null }) { target ->
                scope.launch { model.chooseLink(id, link, target) }
            }
        }
    }
    when (picker) {
        DiaryPicker.REGION -> {
            RegionPickerSheet(state.region, { picker = null }, model::selectRegion, emptyLabel = "All regions")
        }

        DiaryPicker.ISSUE -> {
            IssuePickerSheet(
                issues,
                state.issueId,
                { picker = null },
                model::selectIssue,
                emptyLabel = "All issues",
            )
        }

        null -> {}
    }
}

@Composable
private fun DiaryHeading(
    title: String,
    count: Int,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
        DiaryMutedText(count.toString())
    }
}

@Composable
private fun DiaryFilterChip(
    label: String,
    choice: String?,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = choice != null,
        onClick = onClick,
        label = { Text("$label: ${choice ?: "All"}") },
        modifier =
            Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics {
                contentDescription = "Filter by ${label.lowercase()}"
            },
        leadingIcon = if (choice != null) ({ Icon(Icons.Rounded.Check, contentDescription = null) }) else null,
        trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, contentDescription = null) },
    )
}

@Composable
private fun DiaryChart(
    state: DiaryState,
    region: String,
    onRange: (StatsRange) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        StatsRangeControls(state.range, onRange, Modifier.padding(horizontal = 8.dp))
        if (state.points.isEmpty()) {
            DiaryMutedText("No symptoms for this region in this range.", Modifier.padding(8.dp))
        } else {
            DiaryMutedText("Highest severity per day", Modifier.padding(horizontal = 8.dp))
            var selected by remember(state.points) { mutableStateOf<Int?>(null) }
            LineChart(
                state.points,
                unit = "",
                label = "Severity for $region",
                selectedIndex = selected,
                onSelect = { selected = it },
                itemNoun = "day",
            )
        }
    }
}

@Composable
private fun DeleteSymptomDialog(
    entry: MirrorRow,
    onKeep: () -> Unit,
    onDelete: () -> Unit,
) {
    val data = entry.data
    val severity = (data["severity"] as? JsonPrimitive)?.intOrNull?.let { "$it/10" }
    val summary =
        listOfNotNull(
            data.text("occurredOn")?.let(::formatIsoDay),
            data.text("bodyRegion")?.let(::regionLabel),
            severity,
            data.text("description"),
        ).joinToString(" · ")
    DiaryDeleteDialog("Delete this symptom?", summary, onKeep, onDelete)
}

@Composable
private fun DiaryDeleteDialog(
    title: String,
    summary: String,
    onKeep: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onKeep,
        icon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(title) },
        text = { Text(summary, Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = {
            TextButton(
                onClick = onKeep,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            ) { Text("Keep") }
        },
        confirmButton = {
            TextButton(onClick = onDelete, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}
