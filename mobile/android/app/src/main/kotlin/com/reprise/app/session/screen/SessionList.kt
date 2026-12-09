package com.reprise.app.session.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.BlockReorder
import com.reprise.app.ui.Overline
import com.reprise.app.ui.liftedLayer
import com.reprise.app.ui.reorderBounds
import com.reprise.app.ui.reorderGesture
import com.reprise.core.session.ExerciseGroup
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.groupAdjacent
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private val CARD = RoundedCornerShape(16.dp)
private val BRACKET = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)

/** Frames 14–15: the session as a list, and Edit. Port of the PWA's `ListView` and its header. */
@Composable
fun SessionList(
    model: SessionModel,
    nowMs: Long,
    editing: Boolean,
    saving: Boolean,
    viewModel: SessionViewModel,
    onEditing: (Boolean) -> Unit,
    onBack: () -> Unit,
    onCard: (SessionExercise) -> Unit,
    onAdd: () -> Unit,
    onDeleted: () -> Unit,
    backLabel: String = "Back to Train",
    onSaveRoutine: (() -> Unit)? = null,
    onUpdateRoutine: (() -> Unit)? = null,
    onRecordSymptom: (() -> Unit)? = null,
) {
    val names = model.exercises.zip(model.headings).associate { (e, name) -> e.id to name }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        AppBar(model, editing, onEditing, onBack, backLabel)
        if (model.readOnly) {
            CompletedSummary(
                model,
                nowMs,
                viewModel,
                onLine = onCard,
                onDeleted = onDeleted,
                onSaveRoutine = onSaveRoutine,
                onUpdateRoutine = onUpdateRoutine,
                onRecordSymptom = onRecordSymptom,
            ) { SessionNote(model, viewModel) }
        } else if (editing) {
            EditBlocks(model, names, viewModel)
        } else {
            Facts(model, nowMs, viewModel)
            SessionNote(model, viewModel)
            Blocks(model, names, onCard)
            Actions(saving, viewModel, onAdd, onDeleted, onRecordSymptom)
        }
    }
}

@Composable
private fun AppBar(
    model: SessionModel,
    editing: Boolean,
    onEditing: (Boolean) -> Unit,
    onBack: () -> Unit,
    backLabel: String,
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp),
) {
    if (editing) {
        Spacer(Modifier.size(48.dp))
    } else {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, backLabel) }
    }
    Text(
        if (editing) "Edit ${model.title}" else model.title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
    )
    if (editing) {
        Button(onClick = { onEditing(false) }, modifier = Modifier.padding(end = 8.dp)) { Text("Done") }
    } else if (!model.readOnly) {
        TextButton(onClick = { onEditing(true) }) { Text("Edit") }
    }
}

/** The day and start, the place, and how far the session has got. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(
    model: SessionModel,
    nowMs: Long,
    viewModel: SessionViewModel,
) {
    val colors = MaterialTheme.colorScheme
    var picking by remember { mutableStateOf(false) }
    var placing by remember { mutableStateOf(false) }
    val sets = model.exercises.flatMap { it.sets }
    val clock = workoutClock(model.startedAt, nowMs)
    FlowRow(
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) {
        TextButton(onClick = { picking = true }) {
            Text(sessionDateLine(model.performedOn, model.startedAt, ZoneId.systemDefault()))
        }
        Box {
            TextButton(onClick = { placing = true }) { Text(model.placeName ?: "No place") }
            DropdownMenu(expanded = placing, onDismissRequest = { placing = false }) {
                DropdownMenuItem(text = { Text("No place") }, onClick = {
                    placing = false
                    viewModel.setPlace(null)
                })
                model.placeOptions.forEach { option ->
                    DropdownMenuItem(text = { Text(option.label) }, onClick = {
                        placing = false
                        viewModel.setPlace(option.id)
                    })
                }
            }
        }
        Text(
            "· ${sets.count { it.completed }} of ${sets.size} sets" + clock?.let { " · $it" }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
    if (picking) DayPicker(model.performedOn, model.performedOn, onPick = viewModel::setDate) { picking = false }
}

private fun LocalDate.utcMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

/** A day, `YYYY-MM-DD`; [selected] may be none, and the picker then opens on [month]'s month. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPicker(
    selected: String?,
    month: String,
    onPick: (String) -> Unit,
    latest: String? = null,
    onClose: () -> Unit,
) {
    val defaultYears = DatePickerDefaults.YearRange
    val displayed = LocalDate.parse(month)
    val latestDate = latest?.let(LocalDate::parse)
    val years =
        latestDate?.let {
            defaultYears.first..maxOf(defaultYears.first, it.year, displayed.year)
        } ?: defaultYears
    val monthToShow =
        if (latestDate != null &&
            displayed.year < years.first
        ) {
            displayed.withYear(years.first)
        } else {
            displayed
        }
    val initialSelection = selected?.let(LocalDate::parse)?.takeIf { latestDate == null || it.year in years }
    val lastDay = latestDate?.utcMillis()
    val selectable =
        remember(lastDay) {
            if (lastDay == null) {
                DatePickerDefaults.AllDates
            } else {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis <= lastDay
                }
            }
        }
    // The picker works in UTC midnights; the stored day is a calendar date, so no zone may shift it.
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = initialSelection?.utcMillis(),
            initialDisplayedMonthMillis = monthToShow.utcMillis(),
            yearRange = years,
            selectableDates = selectable,
        )
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                enabled = lastDay == null || state.selectedDateMillis?.let { it <= lastDay } == true,
                onClick = {
                    onClose()
                    state.selectedDateMillis
                        ?.let {
                            Instant
                                .ofEpochMilli(it)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .toString()
                        }?.takeIf { it != selected }
                        ?.let(onPick)
                },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    ) { DatePicker(state) }
}

/**
 * The session note. Typing lives in local state: the write is async and would otherwise snatch the
 * text back; a stored value that is not one of ours (a pull) replaces it. Port of `SessionHeader`.
 */
@Composable
private fun SessionNote(
    model: SessionModel,
    viewModel: SessionViewModel,
) {
    val stored = model.sessionNote.orEmpty()
    var text by remember { mutableStateOf(stored) }
    var previous by remember { mutableStateOf(stored) }
    val sent = remember { mutableListOf<String>() }
    var open by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(stored) {
        if (stored == previous) return@LaunchedEffect
        previous = stored
        val echoed = sent.indexOf(stored)
        if (echoed >= 0) {
            repeat(echoed + 1) { sent.removeAt(0) }
        } else {
            sent.clear()
            text = stored
        }
    }
    if (!open && text.isEmpty()) {
        if (!model.readOnly) {
            TextButton(onClick = { open = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("+ Session note")
            }
        }
        return
    }
    LaunchedEffect(open) { if (open) focus.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            sent += it
            viewModel.setSessionNote(it)
        },
        label = { Text("Session note") },
        readOnly = model.readOnly,
        minLines = 2,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
    )
}

@Composable
private fun Blocks(
    model: SessionModel,
    names: Map<String, String>,
    onCard: (SessionExercise) -> Unit,
) {
    val currentId = model.exercises.getOrNull(model.currentIndex)?.id
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        groupAdjacent(model.exercises).forEach { block ->
            val card = @Composable { e: SessionExercise -> Card(e, names[e.id].orEmpty(), model, currentId, onCard) }
            if (block.exercises.size > 1) {
                Superset { block.exercises.forEach { card(it) } }
            } else {
                card(block.exercises[0])
            }
        }
    }
}

/** The bracket down the side of a superset, and its label. */
@Composable
private fun Superset(content: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier
                .width(8.dp)
                .fillMaxHeight()
                .border(2.dp, MaterialTheme.colorScheme.outline, BRACKET),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("Superset")
            content()
        }
    }

@Composable
private fun Card(
    e: SessionExercise,
    name: String,
    model: SessionModel,
    currentId: String?,
    onCard: (SessionExercise) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val done = e.sets.count { it.completed }
    val state =
        when {
            e.sets.any { it.id in model.records } -> "Record"
            e.sets.isNotEmpty() && done == e.sets.size -> "Done"
            e.id == currentId -> "Now"
            done > 0 -> "Started"
            else -> null
        }
    val current = e.id == currentId
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CARD)
            .background(if (current) colors.surfaceContainer else colors.surfaceContainerLow)
            .then(if (current) Modifier.border(2.dp, colors.primary, CARD) else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onCard(e) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (done > 0) progressLine(e, model.unit) else plannedLine(e, model.unit),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            state?.let {
                Tag(
                    it,
                    primary = it == "Now",
                    icon =
                        if (it ==
                            "Record"
                        ) {
                            Icons.Rounded.EmojiEvents
                        } else {
                            null
                        },
                )
            }
        }
        if (current) ReadLedger(e.sets, model.unit)
    }
}

@Composable
private fun Tag(
    text: String,
    primary: Boolean,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (primary) colors.onPrimaryContainer else colors.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier =
            Modifier
                .background(
                    if (primary) colors.primaryContainer else colors.surfaceContainerHighest,
                    RoundedCornerShape(8.dp),
                ).padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        icon?.let { Icon(it, null, tint = ink, modifier = Modifier.size(14.dp)) }
        Text(text, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

/** The current card's sets, read only (frame 14). */
@Composable
private fun ReadLedger(
    sets: List<ExerciseSet>,
    unit: WeightUnit,
) = Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
    val colors = MaterialTheme.colorScheme
    sets.forEach { set ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).semantics(mergeDescendants = true) {},
        ) {
            val style = MaterialTheme.typography.bodySmall
            val dim = colors.onSurfaceVariant
            Text("${set.setIndex + 1}", style = style, color = dim, modifier = Modifier.width(24.dp))
            Text(set.weightKg?.let { formatWeight(it, unit) }.orEmpty(), style = style, modifier = Modifier.weight(1f))
            Text(ledgerSummary(set.copy(weightKg = null), unit), style = style, modifier = Modifier.weight(1f))
            Box(Modifier.size(24.dp)) {
                if (set.completed) {
                    Icon(Icons.Rounded.Check, "Logged", tint = colors.primary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun Actions(
    saving: Boolean,
    viewModel: SessionViewModel,
    onAdd: () -> Unit,
    onDeleted: () -> Unit,
    onRecordSymptom: (() -> Unit)?,
) {
    var confirming by remember { mutableStateOf(false) }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
            Text("Add exercise", modifier = Modifier.padding(start = 8.dp))
        }
        if (onRecordSymptom != null) RecordSessionSymptomButton(onRecordSymptom)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = viewModel::complete,
                enabled = !saving,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Complete session") }
            TextButton(
                onClick = { confirming = true },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Delete") }
        }
    }
    if (confirming) {
        DeleteDialog(onDismiss = { confirming = false }) { viewModel.delete(onDeleted) }
    }
}

@Composable
internal fun RecordSessionSymptomButton(onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("Record symptom for this session")
    }
}

/** The PWA's confirm before a session and its sets go. */
@Composable
fun DeleteDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text("Delete this session? Its exercises and sets are deleted too.") },
    confirmButton = {
        TextButton(
            onClick = {
                onDismiss()
                onConfirm()
            },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text("Confirm delete") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
)

private fun andList(names: List<String>) =
    if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()

/** Frame 15: handles, arrows and removal; a drag drops where the line shows. */
@Composable
private fun EditBlocks(
    model: SessionModel,
    names: Map<String, String>,
    viewModel: SessionViewModel,
) {
    val blocks = groupAdjacent(model.exercises)
    val reorder = remember(blocks.map { it.exercises.first().id }) { BlockReorder(blocks.size) }
    Text(
        "Drag a block by its handle or use the arrows. A superset moves as one.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    )
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            reorder.DropLine(index)
            Box(Modifier.reorderBounds(reorder, index)) {
                EditBlock(block, index, names, model.unit, reorder, viewModel)
            }
        }
        reorder.DropLine(blocks.size)
    }
    Spacer(Modifier.height(80.dp))
}

@Composable
private fun EditBlock(
    block: ExerciseGroup<SessionExercise>,
    index: Int,
    names: Map<String, String>,
    unit: WeightUnit,
    reorder: BlockReorder,
    viewModel: SessionViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val members = block.exercises.map { names[it.id].orEmpty() }
    val superset = block.exercises.size > 1
    val dragLabel = if (superset) "Drag superset ${andList(members)}" else "Drag ${members[0]}"
    val dragging = reorder.lifted == index
    Column(
        Modifier
            .liftedLayer(reorder, index)
            .reorderGesture(reorder, index, viewModel::moveBlock)
            .fillMaxWidth()
            .clip(CARD)
            .background(if (dragging) colors.surfaceContainerHighest else colors.surfaceContainerLow)
            .padding(4.dp),
    ) {
        block.exercises.forEachIndexed { member, e ->
            val name = members[member]
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (member == 0) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .size(48.dp)
                                .semantics { contentDescription = dragLabel }
                                .reorderGesture(reorder, index, viewModel::moveBlock, hold = false),
                    ) { Icon(Icons.Rounded.DragIndicator, null) }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (member == 0 && dragging) {
                    Text("dragging", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                if (member == 0) {
                    val what = if (superset) "superset" else name
                    IconButton(onClick = { viewModel.moveBlock(index, index - 1) }, enabled = index > 0) {
                        Icon(Icons.Rounded.ArrowUpward, "Move $what up")
                    }
                    IconButton(
                        onClick = { viewModel.moveBlock(index, index + 1) },
                        enabled = index < reorder.count - 1,
                    ) {
                        Icon(Icons.Rounded.ArrowDownward, "Move $what down")
                    }
                }
                IconButton(onClick = { viewModel.removeExercise(e.id, name) }) {
                    Icon(Icons.Outlined.Delete, "Remove $name")
                }
            }
            e.sets.forEach { set ->
                EditSet(set, name, unit) { viewModel.removeSet(e.id, set.id, "Set ${set.setIndex + 1} of $name") }
            }
        }
    }
}

@Composable
private fun EditSet(
    set: ExerciseSet,
    name: String,
    unit: WeightUnit,
    onRemove: () -> Unit,
) = Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val number = set.setIndex + 1
    val work = set.reps?.let { "$it reps" } ?: set.durationSeconds?.let { formatClock(it.toDouble()) } ?: "—"
    Text("$number", style = style, color = color, textAlign = TextAlign.Center, modifier = Modifier.width(48.dp))
    val weight = set.weightKg?.let { formatWeight(it, unit) } ?: "—"
    Text(weight, style = style, color = color, modifier = Modifier.weight(1f))
    Text(work + if (set.completed) " ✓" else "", style = style, color = color, modifier = Modifier.weight(1f))
    // Frame 15 names the set alone; with several exercises open, the name says whose it is.
    IconButton(onClick = onRemove) { Icon(Icons.Outlined.RemoveCircleOutline, "Remove set $number of $name") }
}
