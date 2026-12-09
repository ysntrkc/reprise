package com.reprise.app.measurement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reprise.app.session.screen.DayPicker
import com.reprise.core.formatIsoDay
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.units.WeightUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MeasurementSheet(
    editor: MeasurementEditor,
    unit: WeightUnit,
    online: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    val state =
        rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
            it != SheetValue.Hidden || !editor.busy
        })
    val title = if (editor.editing == null) "Add measurement" else "Edit measurement"
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = state,
        sheetGesturesEnabled = !editor.busy,
    ) {
        Column(Modifier.fillMaxSize().semantics { paneTitle = title }) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onClose, enabled = !editor.busy) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close")
                }
            }
            MeasurementControls(editor, unit, Modifier.weight(1f))
            MeasurementActions(editor, online, onClose, onSave)
        }
        if (editor.confirmDelete) {
            MeasurementDeleteDialog(editor, unit, online, onDelete)
        }
    }
}

@Composable
private fun MeasurementControls(
    editor: MeasurementEditor,
    unit: WeightUnit,
    modifier: Modifier = Modifier,
) {
    val adding = editor.editing == null
    val scroll = rememberScrollState()
    val notice = editor.notice
    LaunchedEffect(notice) {
        if (notice != null) scroll.animateScrollTo(0)
    }
    Column(
        modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (notice != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val icon = if (notice == MeasurementNotice.MERGED) Icons.Rounded.Info else Icons.Rounded.SyncAlt
                Icon(icon, contentDescription = null)
                Text(notice.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        MeasurementDate(editor)
        MeasurementInput(MeasurementField.WEIGHT, editor, unit, Modifier.fillMaxWidth())
        if (adding) MeasurementInput(MeasurementField.BODY_FAT, editor, unit, Modifier.fillMaxWidth())
        val grid = MeasurementField.entries.drop(if (adding) 2 else 1)
        for ((left, right) in grid.chunked(2).filter { it.size == 2 }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MeasurementInput(left, editor, unit, Modifier.weight(1f))
                MeasurementInput(right, editor, unit, Modifier.weight(1f))
            }
        }
        if (!adding) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MeasurementInput(MeasurementField.NECK, editor, unit, Modifier.weight(1f))
                MeasurementNote(editor, Modifier.weight(1f))
            }
        } else {
            MeasurementNote(editor, Modifier.fillMaxWidth())
        }
        editor.saveError?.let { MeasurementError(it, reveal = true) }
        if (!adding) {
            TextButton(
                onClick = editor::openDelete,
                enabled = !editor.busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text("Delete measurement", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun MeasurementDate(editor: MeasurementEditor) {
    var choosing by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { choosing = true },
        enabled = !editor.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = MaterialTheme.shapes.extraSmall,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Date", style = MaterialTheme.typography.labelMedium)
            Text(formatIsoDay(editor.day), style = MaterialTheme.typography.bodyLarge)
        }
        Icon(Icons.Rounded.CalendarToday, contentDescription = null)
    }
    editor.errors["measuredOn"]?.let { MeasurementError(it, reveal = true) }
    if (choosing) {
        DayPicker(editor.day, editor.day, onPick = { editor.day = it }, latest = editor.today) { choosing = false }
    }
}

@Composable
private fun MeasurementInput(
    field: MeasurementField,
    editor: MeasurementEditor,
    unit: WeightUnit,
    modifier: Modifier = Modifier,
) {
    val error = editor.errors[field.key]
    OutlinedTextField(
        value = editor.value(field, unit),
        onValueChange = { editor.type(field, it.replace(',', '.'), unit) },
        modifier = modifier.heightIn(min = 56.dp),
        label = { Text("${field.label} (${field.displayUnit(unit)})") },
        enabled = !editor.busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = error != null,
        supportingText = error?.let { { MeasurementError(it, reveal = editor.errors.keys.first() == field.key) } },
    )
}

@Composable
private fun MeasurementNote(
    editor: MeasurementEditor,
    modifier: Modifier = Modifier,
) {
    val error = editor.errors["note"]
    OutlinedTextField(
        value = editor.note,
        onValueChange = { editor.note = it },
        modifier = modifier.heightIn(min = if (editor.editing == null) 88.dp else 56.dp),
        label = { Text("Note") },
        enabled = !editor.busy,
        isError = error != null,
        supportingText = error?.let { { MeasurementError(it, reveal = editor.errors.keys.first() == "note") } },
    )
}

@Composable
private fun MeasurementActions(
    editor: MeasurementEditor,
    online: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
) {
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
        editor.errors["root"]?.let { MeasurementError(it) }
        if (!online) Text(MEASUREMENT_NEEDS_CONNECTION, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = onClose,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                enabled = !editor.busy,
            ) { Text("Cancel") }
            Button(
                onClick = onSave,
                modifier = Modifier.weight(2f).heightIn(min = 48.dp),
                enabled = online && !editor.busy,
            ) { Text(if (editor.saving) "Saving…" else "Save measurement") }
        }
    }
}

@Composable
private fun MeasurementDeleteDialog(
    editor: MeasurementEditor,
    unit: WeightUnit,
    online: Boolean,
    onDelete: () -> Unit,
) {
    val row = editor.editing ?: return
    val keep = { if (!editor.busy) editor.confirmDelete = false }
    AlertDialog(
        onDismissRequest = keep,
        icon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Delete this measurement?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${formatIsoDay(checkNotNull(row.measuredOn))} · ${row.displayValues(unit)}")
                editor.deleteError?.let { MeasurementError(it) }
                if (!online) {
                    Text(
                        MEASUREMENT_NEEDS_CONNECTION,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = keep,
                enabled = !editor.busy,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Keep") }
        },
        confirmButton = {
            TextButton(
                onClick = onDelete,
                enabled = online && !editor.busy,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(if (editor.deleting) "Deleting…" else "Delete")
            }
        },
    )
}

@Composable
private fun MeasurementError(
    message: String,
    reveal: Boolean = false,
) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(message, reveal) {
        if (reveal) requester.bringIntoView()
    }
    Text(
        message,
        Modifier.bringIntoViewRequester(requester).semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}
