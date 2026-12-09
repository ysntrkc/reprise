package com.reprise.app.routine

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.session.data.MirroredPlace
import com.reprise.app.session.screen.PickerSheet
import com.reprise.core.routine.RoutineDraft

@Composable
fun RoutineEditorScreen(
    viewModel: RoutineEditorViewModel,
    onBack: () -> Unit,
    online: Boolean = false,
    onDuplicate: (String) -> Unit = {},
    onShare: (String) -> Unit = {},
) {
    val draft = viewModel.draft
    val catalogue by viewModel.catalogue.collectAsStateWithLifecycle()
    val places by viewModel.places.collectAsStateWithLifecycle()
    val unit by viewModel.weightUnit.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val notice = remember(viewModel) { viewModel.takeNotice() }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<RoutineEditorDialog?>(null) }
    val back = {
        if (!viewModel.busy && viewModel.savedId == null) {
            focus.clearFocus()
            if (viewModel.dirty) dialog = RoutineEditorDialog.DISCARD else viewModel.leave(onBack)
        }
    }
    PredictiveBackHandler { progress ->
        progress.collect {}
        back()
    }
    LaunchedEffect(viewModel.savedId) {
        if (viewModel.savedId != null) onBack()
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back, enabled = !viewModel.busy, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Train")
            }
            Text(
                "Routine",
                Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            val id = viewModel.id
            if (id != null && draft != null) {
                RoutineEditorMenu(
                    archived = draft.archived == true,
                    enabled = !viewModel.busy,
                    online = online,
                    onDuplicate = {
                        focus.clearFocus()
                        viewModel.duplicate(onDuplicate)
                    },
                    onShare = { onShare(id) },
                    onArchive = {
                        focus.clearFocus()
                        viewModel.toggleArchive()
                    },
                    onDelete = {
                        focus.clearFocus()
                        dialog = RoutineEditorDialog.DELETE
                    },
                )
            }
        }
        if (draft == null) {
            Text(viewModel.loadError ?: "Loading…", Modifier.padding(16.dp))
            return@Column
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            notice?.let { SessionNotice(it) }
            RoutineDetails(draft, places, viewModel)
            RoutineEntries(draft.exercises, catalogue, unit, viewModel)
            if (notice != null && !viewModel.updatedFromSession) {
                Text(
                    "No weights or hold times came from the session. Open an exercise to add them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val canAddExercise = !viewModel.busy && draft.exercises.size < 200
            val colors = MaterialTheme.colorScheme
            val borderColor = if (canAddExercise) colors.outline else colors.outlineVariant
            OutlinedButton(
                onClick = {
                    focus.clearFocus()
                    pickerOpen = true
                },
                enabled = canAddExercise,
                border = null,
                modifier =
                    Modifier.fillMaxWidth().padding(bottom = 12.dp).heightIn(min = 48.dp).drawWithCache {
                        val width = 1.dp.toPx()
                        val stroke =
                            Stroke(
                                width,
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                            )
                        onDrawBehind {
                            drawRoundRect(
                                borderColor,
                                topLeft = Offset(width / 2, width / 2),
                                size = Size(size.width - width, size.height - width),
                                cornerRadius = CornerRadius((size.height - width) / 2),
                                style = stroke,
                            )
                        }
                    },
            ) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Text("Add exercise", Modifier.padding(start = 8.dp))
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            viewModel.draftError?.let { EditorError(it) }
            viewModel.error?.let { EditorError(it) }
            Button(
                onClick = {
                    focus.clearFocus()
                    viewModel.save()
                },
                enabled = !viewModel.busy && draft.name.isNotBlank(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Save") }
        }
    }

    RoutineEditorDialogs(viewModel, dialog, onDismiss = { dialog = null }, onBack = onBack)

    if (pickerOpen) {
        val usage by viewModel.usage.collectAsStateWithLifecycle()
        PickerSheet(
            catalogue = catalogue,
            usage = usage,
            swapping = null,
            swappingName = "",
            onPick = viewModel::addExercise,
            onClose = { pickerOpen = false },
        )
    }
}

@Composable
private fun SessionNotice(notice: String) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.tertiaryContainer, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.BookmarkAdded, null, tint = colors.onTertiaryContainer)
        Text(notice, style = MaterialTheme.typography.bodyMedium, color = colors.onTertiaryContainer)
    }
}

@Composable
private fun RoutineDetails(
    draft: RoutineDraft,
    places: List<MirroredPlace>,
    viewModel: RoutineEditorViewModel,
) {
    var showDescription by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = draft.name,
        onValueChange = viewModel::setName,
        modifier = Modifier.fillMaxWidth(),
        enabled = !viewModel.busy,
        label = { Text("Name") },
        textStyle = MaterialTheme.typography.titleLarge,
        singleLine = true,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val current = places.firstOrNull { it.id == draft.placeId }
        val options = places.filter { !it.archived || it.id == draft.placeId }
        RoutineChoice(
            label = "Place",
            shown = current?.let { if (it.archived) "${it.name} (archived)" else it.name } ?: "No place",
            choices =
                listOf(null to "No place") +
                    options.map { it.id to if (it.archived) "${it.name} (archived)" else it.name },
            enabled = !viewModel.busy,
            leading = { Icon(Icons.Rounded.LocationOn, null, Modifier.size(18.dp)) },
            onChoose = viewModel::setPlace,
        )
        TextButton(
            onClick = { showDescription = !showDescription },
            enabled = !viewModel.busy,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Icon(Icons.AutoMirrored.Rounded.Notes, null, Modifier.size(18.dp))
            Text(
                if (draft.description.isNullOrEmpty()) "Add description" else "Edit description",
                Modifier.padding(start = 6.dp),
            )
        }
    }
    if (showDescription) {
        OutlinedTextField(
            value = draft.description.orEmpty(),
            onValueChange = viewModel::setDescription,
            enabled = !viewModel.busy,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Description") },
        )
    }
}

@Composable
internal fun EditorError(error: String) {
    Text(
        error,
        Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun <T> RoutineChoice(
    label: String,
    shown: String,
    choices: List<Pair<T, String>>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    leading: @Composable (() -> Unit)? = null,
    onChoose: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label, $shown" },
            contentPadding = PaddingValues(horizontal = 10.dp),
        ) {
            leading?.invoke()
            Text(shown, Modifier.weight(1f, fill = false), maxLines = 1)
            Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            choices.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        open = false
                        onChoose(value)
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}
