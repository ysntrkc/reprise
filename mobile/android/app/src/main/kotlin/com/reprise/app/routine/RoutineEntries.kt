package com.reprise.app.routine

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.BlockReorder
import com.reprise.app.ui.liftedLayer
import com.reprise.app.ui.reorderBounds
import com.reprise.app.ui.reorderGesture
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.session.groupAdjacent
import com.reprise.core.units.WeightUnit

@Composable
internal fun RoutineEntries(
    entries: List<RoutineEntry>,
    catalogue: List<CatalogueExercise>,
    unit: WeightUnit,
    viewModel: RoutineEditorViewModel,
) {
    val names = remember(catalogue) { catalogue.associate { it.id to it.name } }

    fun name(entry: RoutineEntry) = entry.exerciseId?.let { names[it] ?: it } ?: entry.customName ?: "Exercise"
    val blocks = remember(entries) { groupAdjacent(entries) }
    val reorder = remember(blocks.map { block -> block.exercises.map { it.id } }) { BlockReorder(blocks.size) }
    var nextIndex = 0
    Column {
        if (blocks.size > 1) {
            Text(
                "Hold an exercise, then drag it up or down. The handle drags at once. " +
                    "Open an exercise for ↑ and ↓. A superset moves as one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        blocks.forEachIndexed { blockIndex, block ->
            val members = block.exercises
            val startIndex = nextIndex
            nextIndex += members.size
            key(members.first().id) {
                reorder.DropLine(blockIndex)
                val handleId = members.firstOrNull { it.id !in viewModel.openEntries }?.id
                val dragLabel =
                    if (members.size == 1) {
                        "Drag ${name(members.single())}"
                    } else {
                        "Drag superset ${andList(members.map(::name))}"
                    }
                Box(Modifier.reorderBounds(reorder, blockIndex)) {
                    SupersetBracket(linked = members.size > 1, modifier = Modifier.liftedLayer(reorder, blockIndex)) {
                        members.forEachIndexed { memberIndex, entry ->
                            key(entry.id) {
                                RoutineEntryCard(
                                    entry,
                                    name(entry),
                                    unit,
                                    viewModel,
                                    reorder,
                                    blockIndex,
                                    dragLabel.takeIf { entry.id == handleId },
                                )
                            }
                            val next = members.getOrNull(memberIndex + 1)
                            if (next != null) {
                                SupersetButton(
                                    name(entry),
                                    name(next),
                                    true,
                                    viewModel.busy,
                                    startIndex + memberIndex,
                                    viewModel::toggleSuperset,
                                )
                            }
                        }
                    }
                }
                val next = entries.getOrNull(startIndex + members.size)
                if (next != null) {
                    SupersetButton(
                        name(members.last()),
                        name(next),
                        false,
                        viewModel.busy,
                        startIndex + members.lastIndex,
                        viewModel::toggleSuperset,
                    )
                }
            }
        }
        reorder.DropLine(blocks.size)
    }
}

private fun andList(names: List<String>) = names.dropLast(1).joinToString(", ") + " and " + names.last()

@Composable
private fun SupersetBracket(
    linked: Boolean,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (linked) {
        Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.width(6.dp).fillMaxHeight().border(
                    2.dp,
                    MaterialTheme.colorScheme.primary,
                    RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp),
                ),
            )
            Column(Modifier.weight(1f), content = content)
        }
    } else {
        Column(modifier = modifier, content = content)
    }
}

@Composable
private fun SupersetButton(
    before: String,
    after: String,
    linked: Boolean,
    busy: Boolean,
    gap: Int,
    onToggle: (Int) -> Unit,
) {
    val focus = LocalFocusManager.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(
            onClick = {
                focus.clearFocus()
                onToggle(gap)
            },
            enabled = !busy,
            modifier =
                Modifier.heightIn(min = 48.dp).semantics {
                    selected = linked
                    contentDescription =
                        if (linked) "Unlink $before and $after" else "Link $before and $after into a superset"
                },
        ) {
            Icon(if (linked) Icons.Rounded.LinkOff else Icons.Rounded.Link, null, Modifier.size(18.dp))
            Text(if (linked) "Superset · unlink" else "Superset", Modifier.padding(start = 6.dp))
        }
    }
}

@Composable
private fun RoutineEntryCard(
    entry: RoutineEntry,
    name: String,
    unit: WeightUnit,
    viewModel: RoutineEditorViewModel,
    reorder: BlockReorder,
    blockIndex: Int,
    dragLabel: String?,
) {
    val open = entry.id in viewModel.openEntries
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val focus = LocalFocusManager.current
    val bringIntoView = remember { BringIntoViewRequester() }
    val invalid = viewModel.invalidEntryId == entry.id
    val lifted = reorder.lifted == blockIndex
    LaunchedEffect(invalid) {
        if (invalid) bringIntoView.bringIntoView()
    }
    val lift =
        if (!open && !viewModel.busy && reorder.count > 1) {
            Modifier.reorderGesture(reorder, blockIndex, viewModel::moveBlock)
        } else {
            Modifier
        }
    Column(
        Modifier.fillMaxWidth().background(
            if (lifted) colors.surfaceContainerHighest else colors.surfaceContainer,
            shape,
        ),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .bringIntoViewRequester(bringIntoView)
                .then(lift),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!open && dragLabel != null && reorder.count > 1) {
                val handle =
                    if (viewModel.busy) {
                        Modifier
                    } else {
                        Modifier.reorderGesture(reorder, blockIndex, viewModel::moveBlock, hold = false)
                    }
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = dragLabel }.then(handle),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.DragIndicator, null)
                }
            }
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 64.dp)
                    .clickable(enabled = !viewModel.busy, role = Role.Button) {
                        focus.clearFocus()
                        viewModel.toggleEntry(entry.id)
                    }.semantics { contentDescription = if (open) "Close $name" else "Open $name" }
                    .padding(start = if (dragLabel == null || open || reorder.count < 2) 16.dp else 0.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        entrySummary(entry, unit),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (lifted && dragLabel != null) {
                    Text(
                        "held · dragging",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                } else {
                    Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
            }
        }
        if (open) {
            if (reorder.count > 1) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    val move = { to: Int ->
                        focus.clearFocus()
                        viewModel.moveBlock(blockIndex, to)
                    }
                    IconButton(onClick = { move(blockIndex - 1) }, enabled = !viewModel.busy && blockIndex > 0) {
                        Icon(Icons.Rounded.ArrowUpward, "Move $name up")
                    }
                    IconButton(
                        onClick = { move(blockIndex + 1) },
                        enabled =
                            !viewModel.busy && blockIndex < reorder.count - 1,
                    ) {
                        Icon(Icons.Rounded.ArrowDownward, "Move $name down")
                    }
                }
            }
            RoutineEntryFields(entry, unit, viewModel)
        }
    }
}
