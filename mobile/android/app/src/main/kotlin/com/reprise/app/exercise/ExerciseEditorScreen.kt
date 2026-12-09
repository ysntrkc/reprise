package com.reprise.app.exercise

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.core.session.LoggingKind

private const val OFFLINE_NOTICE =
    "Creating or changing an exercise needs a connection. " +
        "In a session you can log it by name instead — that works offline."

@Composable
fun ExerciseEditorScreen(
    viewModel: ExerciseEditorViewModel,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    var discarding by rememberSaveable { mutableStateOf(false) }
    val leave = {
        if (viewModel.dirty) discarding = true else onBack()
    }
    PredictiveBackHandler(enabled = viewModel.dirty || viewModel.saving) { progress ->
        progress.collect {}
        if (!viewModel.saving) leave()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        ExerciseAppBar(
            onBack = leave,
            backEnabled = !viewModel.saving,
            close = true,
            title = if (viewModel.editing) "Edit exercise" else "New exercise",
        )
        val draft = viewModel.draft
        if (draft == null) {
            Text(viewModel.unavailable ?: "Loading…", Modifier.padding(horizontal = 16.dp))
        } else {
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!viewModel.online) ExerciseNotice(OFFLINE_NOTICE, isError = false)
                viewModel.error?.let { ExerciseNotice(it, isError = true) }
                EditorFields(draft, enabled = !viewModel.saving, viewModel::change)
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = leave,
                    enabled = !viewModel.saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Cancel") }
                Button(
                    onClick = { viewModel.save(onSaved) },
                    enabled = viewModel.canSave,
                    modifier = Modifier.weight(2f).heightIn(min = 48.dp),
                ) { Text(if (viewModel.saving) "Saving…" else "Save") }
            }
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text("Discard changes?") },
            dismissButton = {
                TextButton(onClick = { discarding = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Keep editing")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        discarding = false
                        onBack()
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Discard") }
            },
        )
    }
}

@Composable
private fun EditorFields(
    draft: ExerciseForm,
    enabled: Boolean,
    change: (ExerciseForm.() -> ExerciseForm) -> Unit,
) {
    ExerciseInput("Name", draft.name, enabled, 160, Modifier.fillMaxWidth()) { text -> change { copy(name = text) } }
    KindPicker(draft.kind, enabled) { newKind -> change { copy(kind = newKind) } }
    Overline("Details · optional", Modifier.padding(top = 4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ExerciseInput("Equipment", draft.equipment, enabled, 40, Modifier.weight(1f)) { text ->
            change { copy(equipment = text) }
        }
        ExerciseInput("Category", draft.category, enabled, 30, Modifier.weight(1f)) { text ->
            change { copy(category = text) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ExerciseInput("Level", draft.level, enabled, 20, Modifier.weight(1f)) { text -> change { copy(level = text) } }
        ExerciseInput("Mechanic", draft.mechanic, enabled, 20, Modifier.weight(1f)) { text ->
            change { copy(mechanic = text) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ExerciseInput("Force", draft.force, enabled, 20, Modifier.weight(1f)) { text -> change { copy(force = text) } }
        Spacer(Modifier.weight(1f))
    }
    ExerciseInput(
        "Primary muscles",
        draft.primaryMuscles,
        enabled,
        400,
        Modifier.fillMaxWidth(),
        "Separate with commas.",
    ) { text ->
        change { copy(primaryMuscles = text) }
    }
    ExerciseInput("Secondary muscles", draft.secondaryMuscles, enabled, 400, Modifier.fillMaxWidth()) { text ->
        change { copy(secondaryMuscles = text) }
    }
    OutlinedTextField(
        value = draft.instructions,
        onValueChange = { text -> change { copy(instructions = text) } },
        enabled = enabled,
        label = { Text("Instructions") },
        supportingText = { Text("One step per line.") },
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun KindPicker(
    kind: LoggingKind,
    enabled: Boolean,
    pick: (LoggingKind) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Overline("Kind")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            LoggingKind.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = kind == option,
                    onClick = { pick(option) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(index, LoggingKind.entries.size),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(option.label) }
            }
        }
    }
}

@Composable
private fun ExerciseInput(
    label: String,
    value: String,
    enabled: Boolean,
    maxLength: Int,
    modifier: Modifier,
    hint: String? = null,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { change(it.take(maxLength)) },
        enabled = enabled,
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        singleLine = true,
        modifier = modifier,
    )
}
