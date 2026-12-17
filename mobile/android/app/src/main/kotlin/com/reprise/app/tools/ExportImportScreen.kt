package com.reprise.app.tools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reprise.app.session.screen.DayPicker
import com.reprise.core.formatIsoDay
import com.reprise.core.tools.ExportOptions
import com.reprise.core.tools.availableExportFormats
import com.reprise.core.tools.fallbackFilename
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Composable
internal fun ExportImportScreen(
    model: ExportImportViewModel,
    online: Flow<Boolean>,
    onBack: () -> Unit,
    belowTopBar: @Composable () -> Unit = {},
) {
    val connected by online.collectAsStateWithLifecycle(initialValue = false)
    val history = viewModel(key = "history-download") { DocumentDownloadViewModel() }
    val templates = viewModel(key = "template-download") { DocumentDownloadViewModel() }
    val formState = rememberSaveableStateHolder()
    val scroll = rememberScrollState()
    val enabled = connected && !history.busy && !templates.busy && !model.busy
    val resolver = LocalContext.current.applicationContext.contentResolver
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) model.chooseFile(resolver, uri)
        }

    if (model.columnsToMap.isNotEmpty()) {
        ImportColumnMapStep(model, connected, onBack, belowTopBar)
        return
    }

    DataToolScreen("Export and import", onBack, belowTopBar, scroll = scroll) {
        if (!connected) ToolCaption(FILES_OFFLINE)
        formState.SaveableStateProvider("export-form") { ExportForm(model, history, enabled) }
        history.error?.let { ToolNotice(it) }
        HorizontalDivider()
        ToolHeading("Import training history")
        TemplateDownloads(model, templates, enabled)
        templates.error?.let { ToolNotice(it) }
        ToolCaption("The file may also be a foreign export; recognised columns are matched by name.")
        OutlinedButton(
            onClick = {
                open.launch(arrayOf("text/csv", "text/comma-separated-values", "application/json", "text/plain"))
            },
            modifier = ToolTarget.fillMaxWidth(),
            enabled = enabled,
        ) {
            Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp))
            Text("Choose a history file", Modifier.padding(start = 8.dp))
        }
        model.error?.let { ToolNotice(it) }
        model.preview?.let { preview ->
            ImportPreview(preview, model, enabled)
        } ?: run {
            if (model.busy) ToolCaption("Previewing…")
        }
    }
}

@Composable
private fun ExportForm(
    model: ExportImportViewModel,
    downloads: DocumentDownloadViewModel,
    enabled: Boolean,
) {
    var resource by rememberSaveable { mutableStateOf("sessions") }
    var format by rememberSaveable { mutableStateOf("CSV") }
    var profile by rememberSaveable { mutableStateOf("FULL") }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    val options = ExportOptions(resource, format, profile, from, to)
    val filename = fallbackFilename(resource, format)
    val download = documentDownload(downloads, fileMime(format), filename) { model.download(options, it) }

    ToolHeading("Export training history")
    ExportChoices("Resource", listOf("sessions", "measurements", "symptoms"), resource, enabled) {
        resource = it
        if (format !in availableExportFormats(it)) format = "CSV"
    }
    ExportChoices("Format", availableExportFormats(resource), format, enabled) { format = it }
    if (resource == "sessions" && format != "PDF") {
        ExportChoices("Profile", listOf("SUMMARY", "FULL"), profile, enabled) { profile = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportDay("From", from, enabled, { from = it }, Modifier.weight(1f))
        ExportDay("To", to, enabled, { to = it }, Modifier.weight(1f))
    }
    Button(onClick = download, modifier = ToolTarget.fillMaxWidth(), enabled = enabled) {
        Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
        Text(if (downloads.busy) "Downloading…" else "Download history", Modifier.padding(start = 8.dp))
    }
    ToolCaption("Opens Android's save screen with \"$filename\"; you pick the folder.")
}

@Composable
private fun ExportChoices(
    label: String,
    choices: List<String>,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    Column {
        ToolCaption(label)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { choice ->
                val text = if (label == "Format") choice else choice.lowercase().replaceFirstChar(Char::uppercaseChar)
                FilterChip(
                    selected = choice == selected,
                    enabled = enabled,
                    onClick = { onSelect(choice) },
                    label = { Text(text) },
                    modifier = ToolTarget,
                )
            }
        }
    }
}

@Composable
private fun ExportDay(
    label: String,
    date: String,
    enabled: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        OutlinedButton(
            onClick = { picking = true },
            modifier = ToolTarget.fillMaxWidth(),
            enabled = enabled,
        ) {
            Text(if (date.isEmpty()) label else "$label · ${formatIsoDay(date)}")
        }
        if (date.isNotEmpty()) {
            IconButton(onClick = { onPick("") }, modifier = ToolTarget, enabled = enabled) {
                Icon(Icons.Rounded.Close, contentDescription = "Clear $label date")
            }
        }
    }
    if (picking) {
        DayPicker(date.ifEmpty { null }, date.ifEmpty { LocalDate.now().toString() }, onPick) { picking = false }
    }
}

@Composable
private fun TemplateDownloads(
    model: ExportImportViewModel,
    downloads: DocumentDownloadViewModel,
    enabled: Boolean,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("CSV", "JSON").forEach { format ->
            val filename = "reprise-session-template.${format.lowercase()}"
            val download = documentDownload(downloads, fileMime(format), filename) { model.template(format, it) }
            OutlinedButton(onClick = download, modifier = ToolTarget, enabled = enabled) {
                Text("Download $format template")
            }
        }
    }
}

private fun fileMime(format: String): String =
    when (format) {
        "CSV" -> "text/csv"
        "JSON" -> "application/json"
        "PDF" -> "application/pdf"
        else -> error("Unknown export format: $format")
    }
