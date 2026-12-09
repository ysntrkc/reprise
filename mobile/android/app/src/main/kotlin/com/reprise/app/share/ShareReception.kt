package com.reprise.app.share

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.ui.Overline
import com.reprise.core.api.model.SharedRoutineEntry
import com.reprise.core.api.model.SharedRoutinePayload
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.entryFigure
import com.reprise.core.stats.formatClock

private const val OPEN_NEEDS_CONNECTION = "Opening a shared routine needs a connection"

@Composable
internal fun ShareReception(
    viewModel: IncomingShareViewModel,
    onAnswered: (String) -> Unit,
    onAdded: (String) -> Unit,
    goToTrain: () -> Unit,
) {
    val online by viewModel.online.collectAsStateWithLifecycle(initialValue = false)
    val add = { viewModel.respond(true, onAnswered, onAdded) }
    when (viewModel.destination) {
        null -> {
            return
        }

        ShareDestination.Paste -> {
            PasteSheet(viewModel)
        }

        is ShareDestination.Incoming -> {
            IncomingSheet(
                viewModel,
                online,
                onDecline = { viewModel.respond(false, onAnswered, onAdded) },
                onAdd = add,
            )
        }

        is ShareDestination.Link -> {
            LinkPreview(viewModel, online, add) {
                viewModel.close()
                goToTrain()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun IncomingSheet(
    viewModel: IncomingShareViewModel,
    online: Boolean,
    onDecline: () -> Unit,
    onAdd: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !viewModel.busy })
    ModalBottomSheet(onDismissRequest = viewModel::close, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val sender = viewModel.preview?.sharedBy?.displayName
                Overline("Shared with you" + (sender?.let { " · from $it" } ?: ""), Modifier.weight(1f))
                TextButton(onClick = viewModel::close, enabled = !viewModel.busy) { Text("Close") }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SharePreviewBody(viewModel, online, SHARE_NEEDS_CONNECTION)
                if (viewModel.preview != null) {
                    ShareCaption(
                        "You get a copy with its exercises, sets, reps, times, rest and notes. Never weights: you set your own.",
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onDecline,
                    enabled = online && !viewModel.busy && !viewModel.unavailable,
                    modifier = Modifier.weight(1f),
                ) { Text("Decline") }
                AddRoutine(onAdd, viewModel.canAdd(online), Modifier.weight(2f))
            }
        }
    }
}

@Composable
private fun LinkPreview(
    viewModel: IncomingShareViewModel,
    online: Boolean,
    onAdd: () -> Unit,
    goToTrain: () -> Unit,
) {
    Dialog(
        onDismissRequest = viewModel::close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = viewModel::close, enabled = !viewModel.busy) {
                        Icon(Icons.Rounded.Close, "Close")
                    }
                    Overline("Shared routine")
                }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (viewModel.unavailable) {
                        PreviewHeading("This link is no longer available")
                        Text("Ask the person who shared it for a new link.")
                        FilledTonalButton(onClick = goToTrain) { Text("Go to Train") }
                    } else {
                        SharePreviewBody(viewModel, online, OPEN_NEEDS_CONNECTION)
                    }
                }
                HorizontalDivider()
                AddRoutine(onAdd, viewModel.canAdd(online), Modifier.fillMaxWidth().padding(16.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PasteSheet(viewModel: IncomingShareViewModel) {
    // The field can contain a credential and must never use rememberSaveable.
    var text by remember { mutableStateOf("") }
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val updateText: (String) -> Unit = {
        text = it
        viewModel.clearRefusal()
    }
    ModalBottomSheet(
        onDismissRequest = viewModel::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PreviewHeading("Add a shared routine")
            ShareCaption("Paste the link someone sent you. You see the routine before anything is added.")
            OutlinedTextField(
                value = text,
                onValueChange = updateText,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Link") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                isError = viewModel.refusedPaste,
                supportingText =
                    if (viewModel.refusedPaste) {
                        { ShareMessage("That is not a Reprise share link. Paste the whole link.", error = true) }
                    } else {
                        null
                    },
                trailingIcon = {
                    IconButton(onClick = {
                        val clip = clipboard?.primaryClip
                        if (clip != null && clip.itemCount > 0) {
                            val item = clip.getItemAt(0)
                            (item.text ?: item.uri?.toString())?.let { updateText(it.toString()) }
                        }
                    }) { Icon(Icons.Rounded.ContentPaste, "Paste from clipboard") }
                },
            )
            ShareCaption(OPEN_NEEDS_CONNECTION)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = viewModel::close, modifier = Modifier.weight(1f)) { Text("Cancel") }
                Button(onClick = { viewModel.paste(text) }, modifier = Modifier.weight(2f)) { Text("Open") }
            }
        }
    }
}

@Composable
private fun SharePreviewBody(
    viewModel: IncomingShareViewModel,
    online: Boolean,
    connectionMessage: String,
) {
    val routine = viewModel.preview
    val error = viewModel.error
    when {
        routine != null -> SharedRoutine(routine)
        online && error == null -> ShareMessage("Loading…")
    }
    if (!online) ShareMessage(connectionMessage, error = true)
    error?.let { ShareMessage(it, error = true) }
}

@Composable
private fun SharedRoutine(routine: SharedRoutinePayload) {
    PreviewHeading(routine.routineName.orEmpty())
    val exercises = routine.exercises.orEmpty()
    val count = exercises.size
    ShareCaption(
        "$count ${if (count == 1) "exercise" else "exercises"}" +
            (routine.description?.takeIf(String::isNotBlank)?.let { " · $it" } ?: ""),
    )
    Column {
        exercises.forEachIndexed { index, exercise ->
            val group = exercise.supersetGroup
            if (group != null && exercises.getOrNull(index - 1)?.supersetGroup != group &&
                exercises.getOrNull(index + 1)?.supersetGroup == group
            ) {
                Overline("Superset", Modifier.padding(top = 8.dp))
            }
            SharedExercise(exercise)
            if (index < exercises.lastIndex) HorizontalDivider()
        }
    }
}

@Composable
private fun SharedExercise(exercise: SharedRoutineEntry) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(exercise.name.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            ShareCaption(exercise.figure())
        }
        exercise.note?.let { ShareCaption(it) }
    }
}

private fun SharedRoutineEntry.figure(): String {
    val duration = targetDurationSeconds
    val figure =
        if (duration != null && targetReps == null && targetSetReps == null) {
            val time = formatClock(duration.toDouble())
            targetSets?.let { "$it × $time" } ?: time
        } else {
            entryFigure(
                RoutineEntry(
                    "",
                    orderIndex = 0,
                    targetSets = targetSets?.toDouble(),
                    targetReps = targetReps,
                    targetSetReps = targetSetReps,
                ),
            )
        }
    return figure + (targetRestSeconds?.let { " · rest ${formatClock(it.toDouble())}" } ?: "")
}

@Composable
private fun PreviewHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
}

private fun IncomingShareViewModel.canAdd(online: Boolean) = online && !busy && !unavailable && preview != null

@Composable
private fun AddRoutine(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Button(onClick, modifier, enabled) {
        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
        Text("Add to my routines")
    }
}
