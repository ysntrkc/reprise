package com.reprise.app.session.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PendingActions
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.reprise.app.ui.Overline
import com.reprise.core.api.model.IncomingShareResponse
import com.reprise.core.recovery.Recovery

private const val FOOTNOTE_START = "Start creates the session on this phone; it syncs when online."

/** Frame 01, with the start sheet (02) and the guard (03) over it. */
@Composable
fun TodayScreen(
    viewModel: TodayViewModel,
    onOpenSession: (String) -> Unit,
    onNewRoutine: () -> Unit = {},
    onEditRoutine: (String) -> Unit = {},
    onPasteLink: () -> Unit = {},
    onIncomingShare: (String) -> Unit = {},
    recovery: Recovery? = null,
    onOpenRecovery: () -> Unit = {},
    showBackgroundHint: Boolean = false,
    onOpenBackgroundSettings: () -> Unit = {},
    onDismissBackgroundHint: () -> Unit = {},
    belowTopBar: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val incoming by viewModel.incoming.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.observeIncoming() }
    }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        AppBar(state?.status, onPasteLink)
        belowTopBar()
        val current = state ?: return@Column
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 24.dp),
        ) {
            if (current.unreadable > 0) {
                Text(
                    "${current.unreadable} sessions could not be read on this device.",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            current.live?.let { LiveSession(it) { onOpenSession(it.id) } }
            if (current.online && incoming.isNotEmpty()) IncomingShares(incoming, onIncomingShare)
            val recentRecovery = recovery?.takeIf { it.hasRecentSession }
            val nextRoutine = recentRecovery?.let { current.routines.firstOrNull() }
            nextRoutine?.let { routine ->
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
                    RoutineTile(routine, viewModel::openRoutine, featured = true)
                }
            }
            if (recentRecovery != null) RecoveryCard(recentRecovery, onOpenRecovery)
            if (showBackgroundHint) BackgroundLimitsCard(onOpenBackgroundSettings, onDismissBackgroundHint)
            val remaining = if (nextRoutine == null) current.routines else current.routines.drop(1)
            if (nextRoutine == null || remaining.isNotEmpty()) Routines(remaining, viewModel::openRoutine)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = viewModel::openEmpty,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Text("Empty session", modifier = Modifier.padding(start = 8.dp))
                }
                FilledTonalButton(
                    onClick = onNewRoutine,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.EditNote, null, modifier = Modifier.size(18.dp))
                    Text("New routine", modifier = Modifier.padding(start = 8.dp))
                }
            }
            current.last?.let { LastCompleted(it) { onOpenSession(it.id) } }
            if (current.archivedRoutines.isNotEmpty()) {
                Column {
                    TextButton(
                        onClick = { showArchived = !showArchived },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(if (showArchived) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                        val action = if (showArchived) "Hide" else "Show"
                        Text("$action archived (${current.archivedRoutines.size})")
                    }
                    if (showArchived) Routines(current.archivedRoutines, viewModel::openRoutine, archived = true)
                }
            }
        }
    }
    val guard = viewModel.guard
    if (guard != null) {
        GuardDialog(guard, viewModel, onOpenSession)
    } else {
        sheet?.let { StartSheet(it, viewModel, onOpenSession, onEditRoutine) }
    }
}

@Composable
private fun AppBar(
    status: String?,
    onPasteLink: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, end = 12.dp),
    ) {
        Text("Train", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        if (status != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                if (status.startsWith("Offline")) {
                    Icon(Icons.Rounded.CloudOff, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        IconButton(onClick = onPasteLink, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.AddLink, "Paste a link")
        }
    }
}

@Composable
private fun IncomingShares(
    shares: List<IncomingShareResponse>,
    onOpen: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Overline("Shared with you")
        shares.forEach { share ->
            val id = share.id ?: return@forEach
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onOpen(id) },
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Inbox, null, tint = colors.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(share.routineName.orEmpty(), style = MaterialTheme.typography.titleMedium)
                    val count = counted(share.exerciseCount ?: 0, "exercise", "exercises")
                    val from =
                        share.sharedBy
                            ?.displayName
                            ?.let { "From $it · " }
                            .orEmpty()
                    Text("$from$count", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun LiveSession(
    live: LiveCard,
    onResume: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.primaryContainer, RoundedCornerShape(24.dp))
                .padding(16.dp),
    ) {
        Overline(live.started, color = colors.onPrimaryContainer)
        Column {
            Text(live.name, style = MaterialTheme.typography.titleLarge, color = colors.onPrimaryContainer)
            Text(live.line, style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer)
        }
        Button(onClick = onResume, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
            Text("Resume", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Routines(
    routines: List<RoutineRow>,
    onOpen: (String) -> Unit,
    archived: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.alpha(if (archived) 0.65f else 1f)) {
        if (!archived) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Overline("Routines")
                Text("Longest ago first", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        if (routines.isEmpty()) {
            Text("No routines yet.", color = colors.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
        routines.forEachIndexed { index, routine ->
            if (index > 0) HorizontalDivider(color = colors.outlineVariant)
            RoutineTile(routine, onOpen, archived = archived)
        }
    }
}

@Composable
private fun RoutineTile(
    routine: RoutineRow,
    onOpen: (String) -> Unit,
    archived: Boolean = false,
    featured: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button) { onOpen(routine.id) }
            .semantics { if (archived) stateDescription = "Archived" }
            .padding(if (featured) 16.dp else 8.dp),
    ) {
        if (featured) Overline("Next routine", Modifier.padding(bottom = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    routine.name,
                    style = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                )
                Text(routine.line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun LastCompleted(
    last: LastRow,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Overline("Last completed", Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button, onClick = onOpen)
                    .heightIn(min = 56.dp)
                    .padding(8.dp),
        ) {
            Icon(Icons.Rounded.CheckCircle, null, tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(last.name, style = MaterialTheme.typography.titleMedium)
                Text(last.line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Text(last.tonnage, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartSheet(
    sheet: SheetView,
    viewModel: TodayViewModel,
    onOpenSession: (String) -> Unit,
    onEditRoutine: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = viewModel::closeSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    sheet.title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontSize = 28.sp,
                    modifier = Modifier.weight(1f),
                )
                sheet.routineId?.let { id ->
                    OutlinedButton(
                        onClick = {
                            viewModel.closeSheet()
                            onEditRoutine(id)
                        },
                        enabled = !viewModel.busy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(18.dp))
                        Text("Edit", modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
            ) {
                PlaceChip(sheet, enabled = !viewModel.busy, onChoose = viewModel::choosePlace)
                sheet.summary?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (sheet.missing) {
                Text(
                    "This routine is no longer on this device.",
                    color = colors.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            Column(Modifier.padding(top = 12.dp)) {
                sheet.groups.forEachIndexed { index, group ->
                    if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                    if (group.size >
                        1
                    ) {
                        Superset(group)
                    } else {
                        PreviewLine(group.single(), Modifier.padding(vertical = 10.dp))
                    }
                }
            }
            Text(
                if (sheet.summary ==
                    null
                ) {
                    FOOTNOTE_START
                } else {
                    "Weights are the first set of each exercise. $FOOTNOTE_START"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            viewModel.error?.let {
                Text(
                    it,
                    color = colors.error,
                    modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            Button(
                onClick = { viewModel.start(onOpenSession) },
                enabled = !viewModel.busy && !sheet.missing,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                Text(sheet.startLabel, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun PlaceChip(
    sheet: SheetView,
    enabled: Boolean,
    onChoose: (String?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            enabled = enabled,
            label = { Text(sheet.placeLabel) },
            leadingIcon = { Icon(Icons.Rounded.LocationOn, null, modifier = Modifier.size(18.dp)) },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, null, modifier = Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            sheet.placeOptions.forEach { (id, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        open = false
                        onChoose(id)
                    },
                )
            }
        }
    }
}

@Composable
private fun PreviewLine(
    row: PreviewRow,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.titleMedium)
            Text(
                buildAnnotatedString {
                    append(row.target)
                    row.reason?.let {
                        append(" · ")
                        withStyle(SpanStyle(color = colors.tertiary)) { append(it) }
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        Text(
            row.weight,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.End,
            color = if (row.weight == "—") colors.onSurfaceVariant else colors.onSurface,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun Superset(group: List<PreviewRow>) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.height(IntrinsicSize.Min).padding(vertical = 8.dp)) {
        // The frame's bracket: a rounded left edge spanning the members.
        Box(
            Modifier
                .width(6.dp)
                .fillMaxHeight()
                .border(2.dp, colors.outline, RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp)),
        )
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Overline("Superset")
            group.forEach { PreviewLine(it) }
        }
    }
}

@Composable
private fun GuardDialog(
    guard: Guard,
    viewModel: TodayViewModel,
    onOpenSession: (String) -> Unit,
) = AlertDialog(
    onDismissRequest = viewModel::cancelGuard,
    icon = { Icon(Icons.Rounded.PendingActions, null, tint = MaterialTheme.colorScheme.tertiary) },
    title = { Text(guard.title, textAlign = TextAlign.Center) },
    text = { Text(guard.body) },
    confirmButton = {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { viewModel.resumeOpen(onOpenSession) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(guard.resumeLabel) }
            TextButton(
                onClick = { viewModel.startAnyway(onOpenSession) },
                colors = ButtonDefaults.textButtonColors(),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Start anyway") }
        }
    },
)
