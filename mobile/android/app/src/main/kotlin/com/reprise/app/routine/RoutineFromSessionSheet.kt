package com.reprise.app.routine

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.app.ui.SheetHeader
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.jsString
import com.reprise.core.routine.EntryChange
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.entryFigure
import com.reprise.core.session.groupAdjacent
import com.reprise.core.stats.formatClock

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutineFromSessionSheet(
    viewModel: RoutineFromSessionViewModel,
    catalogue: Map<String, CatalogueExercise>,
    placeName: String?,
    onOpenRoutine: (String, String, Boolean) -> Unit,
) {
    val preview = viewModel.preview
    if (preview == null) {
        viewModel.error?.let { error ->
            AlertDialog(
                onDismissRequest = viewModel::close,
                title = { Text("Update routine") },
                text = { PreviewNotice(error, warning = true) },
                confirmButton = { TextButton(onClick = viewModel::close) { Text("Close") } },
            )
        }
        return
    }
    val update = preview.target != null
    val name = preview.draft.name
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !viewModel.saving })
    val exerciseName: (RoutineEntry) -> String = { entry ->
        entry.exerciseId?.let { catalogue[it]?.name ?: it } ?: entry.customName ?: "Exercise"
    }
    ModalBottomSheet(onDismissRequest = viewModel::close, sheetState = sheet) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(if (update) "Update $name" else "Save as routine", viewModel::close, !viewModel.saving)
            if (update) {
                UpdatePreview(preview, viewModel.hasDraft, exerciseName)
            } else {
                val focus = remember { FocusRequester() }
                LaunchedEffect(viewModel.nameError) {
                    if (viewModel.nameError) focus.requestFocus()
                }
                OutlinedTextField(
                    value = viewModel.name,
                    onValueChange = viewModel::changeName,
                    label = { Text("Name") },
                    singleLine = true,
                    enabled = !viewModel.saving,
                    isError = viewModel.nameError,
                    supportingText = if (viewModel.nameError) ({ Text("Give the routine a name.") }) else null,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Overline(exerciseCount(preview.draft.exercises.size) + (placeName?.let { " · at $it" } ?: ""))
                PreviewEntries(preview.draft.exercises, exerciseName, showBodyweight = true)
                Caption(
                    "Sets, reps and rest come from your working sets; warm-ups are left out. Weights and hold or " +
                        "cardio times are not saved, so set those in the routine if you want them.",
                )
            }
            viewModel.error?.let { PreviewNotice(it, warning = true) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = viewModel::close,
                    enabled = !viewModel.saving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (preview.writable) "Cancel" else "Close") }
                if (preview.writable) {
                    Button(
                        onClick = { viewModel.submit(onOpenRoutine) },
                        enabled = !viewModel.saving && viewModel.draftReady,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text(
                            when {
                                update && viewModel.saving -> "Updating…"
                                viewModel.saving -> "Saving…"
                                update -> "Update routine"
                                else -> "Save routine"
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdatePreview(
    preview: SessionRoutinePreview,
    hasDraft: Boolean,
    exerciseName: (RoutineEntry) -> String,
) {
    val plan = checkNotNull(preview.plan)
    val name = plan.draft.name
    if (plan.empty) {
        PreviewNotice("This session has no exercises, so it cannot update $name.")
        return
    }
    if (plan.unchanged) {
        PreviewNotice("This session followed $name exactly. There is nothing to update.")
        return
    }
    if (preview.changedSince) {
        PreviewNotice(
            "$name was changed after this session started. Updating replaces its exercise list with this session’s.",
            warning = true,
        )
    }
    if (hasDraft) {
        PreviewNotice(
            "You have unsaved edits to $name from the routine editor. Updating discards them.",
            warning = true,
        )
    }
    Overline("$name after the update · ${exerciseCount(plan.draft.exercises.size)}")
    PreviewEntries(plan.draft.exercises, exerciseName, plan.changes)
    if (plan.removed.isNotEmpty()) {
        Overline("Removed")
        plan.removed.forEach {
            Text(
                exerciseName(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textDecoration = TextDecoration.LineThrough,
            )
        }
    }
    Caption(
        "The order, supersets and number of sets follow this session. Reps, times, rest, starting weights and notes " +
            "stay as they are in $name; a new exercise takes them from this session. Weights are not written: " +
            "your next session takes them from your history, as it does now.",
    )
}

@Composable
private fun PreviewEntries(
    entries: List<RoutineEntry>,
    exerciseName: (RoutineEntry) -> String,
    changes: Map<String, EntryChange> = emptyMap(),
    showBodyweight: Boolean = false,
) {
    Column {
        groupAdjacent(entries).forEachIndexed { index, group ->
            if (index != 0) HorizontalDivider()
            val grouped = group.exercises.size > 1
            Column(
                if (grouped) {
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp)
                        .semantics { contentDescription = "Superset" }
                } else {
                    Modifier
                },
            ) {
                group.exercises.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(exerciseName(entry), style = MaterialTheme.typography.titleSmall)
                            if (showBodyweight && entry.bodyweight == true) Caption("bodyweight")
                            changes[entry.id]?.let { change ->
                                Caption(
                                    if (change.added) {
                                        "New"
                                    } else {
                                        "sets ${jsString(
                                            checkNotNull(change.setsFrom),
                                        )} → ${jsString(checkNotNull(change.setsTo))}"
                                    },
                                )
                            }
                        }
                        Text(
                            previewFigure(entry),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(0.65f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Caption(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
private fun PreviewNotice(
    text: String,
    warning: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (warning) colors.errorContainer else colors.surfaceContainerHigh,
                    RoundedCornerShape(12.dp),
                ).padding(12.dp)
                .semantics { liveRegion = if (warning) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        color = if (warning) colors.onErrorContainer else colors.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
}

private fun exerciseCount(count: Int) = "$count ${if (count == 1) "exercise" else "exercises"}"

private fun previewFigure(entry: RoutineEntry): String {
    if ((entry.targetSets ?: 0.0) <= 0) return "—"
    val duration = entry.targetDurationSeconds
    val figure =
        if (duration != null && entry.targetReps == null && entry.targetSetReps == null) {
            "${jsString(checkNotNull(entry.targetSets))} × ${formatClock(duration)}"
        } else {
            entryFigure(entry)
        }
    return figure + (entry.targetRestSeconds?.let { " · rest ${formatClock(it)}" } ?: "")
}
