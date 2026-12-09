package com.reprise.app.routine

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.core.jsString
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.entryFigure
import com.reprise.core.routine.missingRepsSet
import com.reprise.core.routine.rowsOf
import com.reprise.core.session.LoggingKind
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay

private val kinds =
    listOf(
        LoggingKind.STRENGTH to "Strength",
        LoggingKind.CARDIO to "Cardio",
        LoggingKind.HOLD to "Hold",
    )
private val restChoices = listOf(0, 30, 60, 90, 120, 150, 180, 240, 300)

internal fun entrySummary(
    entry: RoutineEntry,
    unit: WeightUnit,
): String {
    val kind = entry.kind ?: LoggingKind.STRENGTH
    val rest = "rest ${entry.targetRestSeconds?.let(::formatClock) ?: "Default"}"
    if (kind != LoggingKind.STRENGTH) {
        val time = entry.targetDurationSeconds?.let(::timePerSet) ?: "—"
        val count = entry.targetSets?.let(::jsString) ?: "—"
        val hold = if (kind == LoggingKind.HOLD) " hold" else ""
        return "$count × $time$hold · $rest"
    }
    val weights = (entry.targetSetWeightsKg ?: listOf(entry.targetWeightKg)).filterNotNull()
    val low = weights.minOrNull()
    val high = weights.maxOrNull()
    val weight =
        when {
            low == null && entry.bodyweight == true -> "bodyweight"
            low == null -> null
            low == high -> formatWeight(low, unit, signed = entry.bodyweight == true)
            else -> "${jsString(toDisplay(low, unit))}–${formatWeight(high!!, unit)}"
        }
    return listOfNotNull(entryFigure(entry), weight, rest).joinToString(" · ")
}

@Composable
internal fun RoutineEntryFields(
    entry: RoutineEntry,
    unit: WeightUnit,
    viewModel: RoutineEditorViewModel,
) {
    val kind = entry.kind ?: LoggingKind.STRENGTH
    val focus = LocalFocusManager.current
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (kind == LoggingKind.STRENGTH) Overline("Logged as")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { contentDescription = "Logged as" }) {
            kinds.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = kind == value,
                    onClick = {
                        focus.clearFocus()
                        viewModel.setKind(entry.id, value)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, kinds.size),
                    enabled = !viewModel.busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
        if (kind == LoggingKind.STRENGTH) {
            Bodyweight(entry, viewModel)
            StrengthRows(entry, unit, viewModel)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                RestChoice(entry, viewModel, Modifier.weight(1f))
                Note(entry, viewModel, Modifier.weight(2f))
            }
        } else {
            TimedTargets(entry, kind, viewModel)
            Note(entry, viewModel, Modifier.fillMaxWidth())
        }
        TextButton(
            onClick = {
                focus.clearFocus()
                viewModel.removeExercise(entry.id)
            },
            enabled = !viewModel.busy,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
            Text("Remove exercise", Modifier.padding(start = 8.dp), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun Bodyweight(
    entry: RoutineEntry,
    viewModel: RoutineEditorViewModel,
) {
    val checked = entry.bodyweight == true
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            value = checked,
            enabled = !viewModel.busy,
            role = Role.Switch,
            onValueChange = { viewModel.setBodyweight(entry.id, it) },
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Bodyweight", style = MaterialTheme.typography.titleMedium)
            Hint("Weight is added load, not the total")
        }
        Switch(checked = checked, onCheckedChange = null, enabled = !viewModel.busy)
    }
}

@Composable
private fun StrengthRows(
    entry: RoutineEntry,
    unit: WeightUnit,
    viewModel: RoutineEditorViewModel,
) {
    val rows = rowsOf(entry)
    val missing = missingRepsSet(entry)
    val focus = LocalFocusManager.current
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier =
            Modifier.semantics {
                contentDescription = "Sets"
            },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Set", Modifier.width(28.dp), style = MaterialTheme.typography.labelSmall)
            Text("Reps", Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            Text("Starting weight", Modifier.weight(1.4f), style = MaterialTheme.typography.labelSmall)
            androidx.compose.foundation.layout
                .Spacer(Modifier.width(48.dp))
        }
        rows.reps.forEachIndexed { index, reps ->
            val number = index + 1
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$number", Modifier.width(28.dp))
                CommitField(
                    value = reps,
                    label = "Set $number reps",
                    enabled = !viewModel.busy,
                    modifier = Modifier.weight(1f),
                    isError = missing == number,
                    onCommit = { viewModel.setReps(entry.id, index, it) },
                )
                CommitField(
                    value =
                        rows.weights
                            .getOrNull(index)
                            ?.let { jsString(toDisplay(it, unit)) }
                            .orEmpty(),
                    label = "Set $number starting weight",
                    enabled = !viewModel.busy,
                    modifier = Modifier.weight(1.4f),
                    keyboard = KeyboardType.Decimal,
                    suffix = unit.label,
                    onCommit = { viewModel.setWeight(entry.id, index, it, unit) },
                )
                IconButton(
                    onClick = {
                        focus.clearFocus()
                        viewModel.removeSet(entry.id, index)
                    },
                    enabled = !viewModel.busy && rows.reps.size > 1,
                    modifier = Modifier.size(48.dp),
                ) { Icon(Icons.Rounded.Close, "Remove set $number") }
            }
        }
    }
    missing?.let { EditorError("Give set $it its reps, or clear them all") }
    FilledTonalButton(
        onClick = {
            focus.clearFocus()
            viewModel.addSet(entry.id)
        },
        enabled = !viewModel.busy && rows.reps.size < 100,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
        Text("Add set", Modifier.padding(start = 6.dp))
    }
    Hint(
        "Type into any set while the column is empty and every set takes that value. " +
            "After that, each set changes on its own. Starting weights are used until you have history for this exercise.",
    )
}

@Composable
private fun TimedTargets(
    entry: RoutineEntry,
    kind: LoggingKind,
    viewModel: RoutineEditorViewModel,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CommitField(
            value = entry.targetSets?.let(::jsString).orEmpty(),
            label = "Sets",
            visibleLabel = "Sets",
            enabled = !viewModel.busy,
            modifier = Modifier.weight(1f),
            keyboard = KeyboardType.Number,
            onCommit = { raw -> viewModel.setTimedSets(entry.id, raw.toIntOrNull()?.takeIf { it in 0..100 }) },
        )
        CommitField(
            value = entry.targetDurationSeconds?.let(::timePerSet).orEmpty(),
            label = "Time per set",
            visibleLabel = "Time",
            enabled = !viewModel.busy,
            modifier = Modifier.weight(1.2f),
            onCommit = { viewModel.setDuration(entry.id, parseTimePerSet(it)) },
        )
        RestChoice(entry, viewModel, Modifier.weight(1.1f))
    }
    Hint(
        if (kind == LoggingKind.HOLD) {
            "A hold is timed on the session screen. Time per set is minutes and seconds."
        } else {
            "Distance and pace are logged in the session. Default rest is the one in Settings → Logging."
        },
    )
}

private fun timePerSet(totalSeconds: Double): String {
    val seconds = totalSeconds.toLong()
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private fun parseTimePerSet(raw: String): Int? {
    val time = raw.trim().split(':')
    if (time.size != 2) return null
    val minutes = time[0].toIntOrNull()?.takeIf { it >= 0 } ?: return null
    val seconds = time[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return (minutes * 60L + seconds).takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}

@Composable
private fun RestChoice(
    entry: RoutineEntry,
    viewModel: RoutineEditorViewModel,
    modifier: Modifier,
) {
    val rest = entry.targetRestSeconds?.toInt()
    val focus = LocalFocusManager.current
    Column(modifier) {
        Text("Rest", style = MaterialTheme.typography.labelSmall)
        RoutineChoice(
            label = "Rest",
            shown = rest?.let { formatClock(it.toDouble()) } ?: "Default",
            choices =
                listOf(null to "Default") +
                    (restChoices + listOfNotNull(rest)).distinct().sorted().map { it to formatClock(it.toDouble()) },
            enabled = !viewModel.busy,
            modifier = Modifier.fillMaxWidth(),
            onChoose = {
                focus.clearFocus()
                viewModel.setRest(entry.id, it)
            },
        )
    }
}

@Composable
private fun Note(
    entry: RoutineEntry,
    viewModel: RoutineEditorViewModel,
    modifier: Modifier,
) {
    OutlinedTextField(
        value = entry.note.orEmpty(),
        onValueChange = { viewModel.setNote(entry.id, it) },
        label = { Text("Note") },
        enabled = !viewModel.busy,
        modifier = modifier,
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Fill-down occurs on commitment so typing 140 cannot seed the other sets with 1. */
@Composable
private fun CommitField(
    value: String,
    label: String,
    enabled: Boolean,
    modifier: Modifier,
    visibleLabel: String? = null,
    isError: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    suffix: String? = null,
    onCommit: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    LaunchedEffect(value) { if (!focused) text = value }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = visibleLabel?.let { shown -> { Text(shown) } },
        suffix = suffix?.let { unit -> { Text(unit) } },
        enabled = enabled,
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier =
            modifier.heightIn(min = 48.dp).semantics { contentDescription = label }.onFocusChanged {
                if (focused && !it.isFocused && text != value) {
                    onCommit(text)
                    text = value
                }
                focused = it.isFocused
            },
    )
}
