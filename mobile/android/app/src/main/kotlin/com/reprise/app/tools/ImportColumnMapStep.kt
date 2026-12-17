package com.reprise.app.tools

import android.icu.text.ListFormatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.reprise.core.api.model.ImportColumnPreview
import com.reprise.core.tools.COLUMN_TARGETS
import com.reprise.core.tools.IGNORE_COLUMN
import com.reprise.core.tools.UNCHOSEN_COLUMN
import com.reprise.core.tools.duplicateIndexes
import com.reprise.core.tools.initialChoices
import com.reprise.core.tools.missingRequirements
import java.util.Locale

@Composable
internal fun ImportColumnMapStep(
    model: ExportImportViewModel,
    connected: Boolean,
    onBack: () -> Unit,
    belowTopBar: @Composable () -> Unit,
) {
    val columns = model.columnsToMap
    var choices by rememberSaveable(
        columns,
        stateSaver = listSaver(save = { it }, restore = { it }),
    ) { mutableStateOf(initialChoices(columns)) }
    val missing = missingRequirements(choices)
    val duplicates = duplicateIndexes(choices).toSet()
    val ready = missing.isEmpty() && duplicates.isEmpty()
    val enabled = connected && !model.busy
    val status = mappingStatus(missing, duplicates.map { columns[it].header })
    DataToolScreen(
        "Export and import",
        onBack,
        belowTopBar,
        footer = {
            MapFooter(status, ready, enabled, model.busy) { model.previewWithMap(choices) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolCaption("IMPORT TRAINING HISTORY")
            Text("Map CSV columns", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            ToolCaption("Choose a date, an exercise name and at least one measure: weight, reps, duration or distance.")
        }
        if (!connected) ToolCaption(FILES_OFFLINE)
        model.error?.let { MapPreviewError(it) }
        ToolCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Description, contentDescription = null)
                Column {
                    Text(model.filename.orEmpty(), style = MaterialTheme.typography.titleSmall)
                    ToolCaption("Generic CSV · ${columns.size} columns")
                }
            }
        }
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { ToolCaption("File column and samples") }
                Column(Modifier.weight(1f)) { ToolCaption("Reprise column") }
            }
            HorizontalDivider()
            columns.forEachIndexed { index, column ->
                MapRow(column, choices[index], index in duplicates, enabled) { target ->
                    choices = choices.mapIndexed { at, current -> if (at == index) target else current }
                }
                HorizontalDivider()
            }
        }
        TextButton(onClick = model::abandonColumnMap, modifier = ToolTarget, enabled = !model.busy) {
            Text("Choose another file")
        }
    }
}

@Composable
private fun MapPreviewError(message: String) {
    val location = remember { BringIntoViewRequester() }
    LaunchedEffect(message) { location.bringIntoView() }
    Box(Modifier.bringIntoViewRequester(location)) { ToolNotice(message) }
}

@Composable
private fun MapRow(
    column: ImportColumnPreview,
    choice: String,
    duplicate: Boolean,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(column.header, style = MaterialTheme.typography.titleSmall)
            column.samples.forEach { ToolCaption(it) }
        }
        Box(Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier =
                    ToolTarget.fillMaxWidth().semantics {
                        contentDescription = "Reprise column for ${column.header}"
                        stateDescription = mapLabel(choice)
                        if (duplicate) error("This Reprise column is used more than once")
                    },
                enabled = enabled,
                shape = MaterialTheme.shapes.extraSmall,
                border =
                    if (duplicate) {
                        BorderStroke(
                            2.dp,
                            MaterialTheme.colorScheme.error,
                        )
                    } else {
                        ButtonDefaults.outlinedButtonBorder(enabled)
                    },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(mapLabel(choice), Modifier.weight(1f))
                Icon(Icons.Rounded.ExpandMore, contentDescription = null, Modifier.size(20.dp))
            }
            DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
                (listOf(UNCHOSEN_COLUMN) + COLUMN_TARGETS.keys + IGNORE_COLUMN).forEach { target ->
                    DropdownMenuItem(
                        text = { Text(mapLabel(target)) },
                        onClick = {
                            expanded = false
                            onSelect(target)
                        },
                        modifier = ToolTarget,
                        trailingIcon = if (choice == target) ({ Icon(Icons.Rounded.Check, "Selected") }) else null,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapFooter(
    status: String,
    ready: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onPreview: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (ready) colors.onSurfaceVariant else colors.error
    Surface(color = colors.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (ready) Icons.Rounded.Check else Icons.Rounded.Warning, null, Modifier.size(20.dp), tint = tint)
                Text(status, style = MaterialTheme.typography.bodySmall, color = tint)
            }
            Button(onPreview, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled && ready) {
                Text(if (busy) "Previewing…" else "Preview")
            }
        }
    }
}

private fun mapLabel(target: String): String =
    when (target) {
        IGNORE_COLUMN -> "Ignore"
        else -> COLUMN_TARGETS[target] ?: "Choose column"
    }

private fun mappingStatus(
    missing: List<String>,
    duplicates: List<String>,
): String {
    val list = ListFormatter.getInstance(Locale.ENGLISH)
    return buildList {
        if (duplicates.isNotEmpty()) add("Use different Reprise columns for ${list.format(duplicates)}.")
        if (missing.isNotEmpty()) add("Still needed: ${list.format(missing)}.")
    }.joinToString(" ").ifEmpty { "Ready to preview." }
}
