package com.reprise.app.session.screen

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.routine.RoutineFromSessionSheet
import com.reprise.app.routine.RoutineFromSessionViewModel
import com.reprise.app.session.rest.Foreground
import com.reprise.app.symptom.RecordSymptomSheet
import com.reprise.app.symptom.SymptomEditorViewModel
import com.reprise.app.symptom.SymptomReads
import com.reprise.app.ui.Overline
import com.reprise.core.jsString
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RecordBest
import com.reprise.core.session.RecordHit
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.elapsedSeconds
import com.reprise.core.session.formatRecordValue
import com.reprise.core.stats.formatClock
import com.reprise.core.symptom.ExerciseLinkable
import com.reprise.core.symptom.SymptomPrefill
import com.reprise.core.symptom.formatReminderNote
import com.reprise.core.symptom.reminderFor
import com.reprise.core.symptom.sessionPrefill
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The swipe region's test tag. */
const val FOCUS_REGION = "focus-region"

/** A swipe that starts this close to an edge belongs to the system's back gesture (spec §5.1). */
private val EDGE_GUARD = 24.dp
private val SWIPE = 50.dp
private val PULL = 70.dp

/** The wall clock, re-read every second while shown. */
@Composable
private fun rememberNow(now: () -> Long): Long {
    val value by produceState(now()) {
        while (true) {
            value = now()
            delay(1_000)
        }
    }
    return value
}

/** What sheet is up over the session. */
private sealed interface Sheet {
    data class Detail(
        val id: String,
    ) : Sheet

    data class Swap(
        val id: String,
    ) : Sheet

    data class Symptom(
        val prefill: SymptomPrefill,
    ) : Sheet

    data object Add : Sheet
}

/** How long Undo stays on offer after a removal. */
private const val UNDO_MS = 6_000L
private const val RECORD_MS = 5_000L

/** Frames 04–07 (Focus) and 14–17 (List, Edit, the picker, the detail sheet) over [SessionViewModel]. */
@Composable
internal fun SessionScreen(
    viewModel: SessionViewModel,
    onBack: () -> Unit,
    onDeleted: () -> Unit = onBack,
    /** The back arrow's name: where back leads. */
    backLabel: String = "Back to Train",
    loadExercisePicture: suspend (String, Int) -> Bitmap? = { _, _ -> null },
    routineActions: RoutineFromSessionViewModel? = null,
    onOpenRoutine: (String, String, Boolean) -> Unit = { _, _, _ -> },
    symptomReads: SymptomReads? = null,
    newSymptomEditor: ((SymptomPrefill) -> SymptomEditorViewModel)? = null,
) {
    var restOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val model by viewModel.model.collectAsStateWithLifecycle()
    val nowMs = rememberNow(viewModel::nowMs)
    val open = model?.readOnly == false
    val view = LocalView.current
    // The PWA's wake lock: an open session keeps the screen on.
    DisposableEffect(open) {
        view.keepScreenOn = open
        onDispose { view.keepScreenOn = false }
    }
    // The rest alarm stays quiet only for the session on screen (it buzzes itself).
    DisposableEffect(viewModel.id) {
        Foreground.session = viewModel.id
        onDispose { if (Foreground.session == viewModel.id) Foreground.session = null }
    }
    Surface(Modifier.fillMaxSize()) {
        val current = model
        if (current == null) {
            if (viewModel.missing) {
                Column(Modifier.padding(16.dp)) {
                    Text("Session not found.")
                    TextButton(onClick = onBack) { Text("Back") }
                }
            }
            return@Surface
        }
        val recordSymptom: ((SessionExercise?) -> Unit)? =
            newSymptomEditor?.let {
                { exercise ->
                    val linked = exercise?.let { ExerciseLinkable(it.exerciseId, it.customName) }
                    sheet = Sheet.Symptom(sessionPrefill(viewModel.id, current.draft.performedOn, linked))
                }
            }
        val covered = restOpen && current.rest != null && !current.readOnly
        // The rest screen is modal: what lies under it is not read out or reachable.
        Column(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
            viewModel.error?.let { Banner(it, error = true) }
            viewModel.record?.let { note ->
                LaunchedEffect(note) {
                    delay(RECORD_MS)
                    viewModel.dropRecord()
                }
                RecordBanner(note, current.unit)
            }
            viewModel.note?.let { Banner(it, error = false) }
            val focus = current.focus
            val listed = current.readOnly || viewModel.view == SessionView.LIST || focus == null
            // Only Done leaves Edit, so the list stays up; a pull that completes the session ends it.
            val editingNow = editing && !current.readOnly
            Box(Modifier.weight(1f)) {
                if (listed) {
                    SessionList(
                        current,
                        nowMs,
                        editingNow,
                        viewModel.saving,
                        viewModel,
                        onEditing = { editing = it },
                        onBack = onBack,
                        backLabel = backLabel,
                        onCard = { e -> if (current.readOnly) sheet = Sheet.Detail(e.id) else viewModel.focus(e.id) },
                        onAdd = { sheet = Sheet.Add },
                        onRecordSymptom = recordSymptom?.let { { it(null) } },
                        onDeleted = onDeleted,
                        onSaveRoutine = routineActions?.let { { it.open(current.draft) } },
                        onUpdateRoutine =
                            routineActions?.let { actions ->
                                current.routineForUpdate?.let { { actions.open(current.draft, it) } }
                            },
                    )
                } else {
                    Focus(
                        current,
                        focus,
                        nowMs,
                        viewModel,
                        symptomReads = symptomReads,
                        onDetail = { sheet = Sheet.Detail(it) },
                        onSwap = { sheet = Sheet.Swap(it) },
                    )
                }
            }
            // Completing clears the undo, and a pull that completes moves the version on, which does too.
            viewModel.undo?.let { undo ->
                LaunchedEffect(undo) {
                    delay(UNDO_MS)
                    viewModel.dropUndo()
                }
                UndoBar("${undo.label} removed", enabled = !viewModel.saving, onUndo = viewModel::restore)
            }
            val rest = current.rest
            if (rest != null && !current.readOnly) {
                RestBar(
                    rest,
                    nowMs,
                    current.next,
                    onOpen = { restOpen = true },
                    onAdjust = viewModel::adjustRest,
                    onStop = viewModel::stopRest,
                )
            }
            // Frame 18: Complete stays under a rest still running; any other step waits for the rest.
            if (!editingNow && (current.rest == null || current.primary == Primary.Complete)) {
                current.primary?.let { Footer(it, nowMs, viewModel) }
            }
        }
        Sheets(sheet, current, viewModel, loadExercisePicture, recordSymptom, newSymptomEditor) { sheet = null }
        if (routineActions != null) {
            val target = routineActions.preview?.target
            if (current.readOnly && (target == null || current.routineForUpdate?.id == target.id)) {
                RoutineFromSessionSheet(routineActions, current.catalogue, current.placeName, onOpenRoutine)
            } else {
                LaunchedEffect(routineActions, routineActions.saving) { routineActions.close() }
            }
        }
        val rest = current.rest
        if (restOpen && rest != null && !current.readOnly) {
            RestScreen(
                rest,
                nowMs,
                current.next,
                current.nextLoad,
                current.nextSetNumber,
                onAdjust = viewModel::adjustRest,
                onPause = viewModel::pauseRest,
                onResume = viewModel::resumeRest,
                onStop = viewModel::stopRest,
                onHide = { restOpen = false },
            )
        }
    }
}

@Composable
private fun Sheets(
    sheet: Sheet?,
    model: SessionModel,
    viewModel: SessionViewModel,
    loadExercisePicture: suspend (String, Int) -> Bitmap?,
    recordSymptom: ((SessionExercise?) -> Unit)?,
    newSymptomEditor: ((SymptomPrefill) -> SymptomEditorViewModel)?,
    onClose: () -> Unit,
) {
    val named = { id: String -> model.exercises.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
    when (sheet) {
        null -> {}

        Sheet.Add -> {
            PickerSheet(model.catalogue.values, model.usage, null, "", { viewModel.pick(it, swapping = null) }, onClose)
        }

        is Sheet.Swap -> {
            named(sheet.id)?.let { index ->
                val e = model.exercises[index]
                PickerSheet(model.catalogue.values, model.usage, e, model.headings[index], {
                    viewModel.pick(it, swapping = e.id)
                }, onClose)
            }
        }

        is Sheet.Symptom -> {
            if (newSymptomEditor != null) RecordSymptomSheet(sheet.prefill, newSymptomEditor, onClose)
        }

        is Sheet.Detail -> {
            named(sheet.id)?.let { index ->
                val e = model.exercises[index]
                DetailSheet(
                    e,
                    model.headings[index],
                    e.exerciseId?.let { model.catalogue[it] },
                    model.fromRoutine,
                    model.readOnly,
                    onKind = { viewModel.setKind(e.id, it) },
                    onCue = { viewModel.setCue(e.id, it) },
                    loadPicture = loadExercisePicture,
                    onRecordSymptom = recordSymptom?.let { { it(e) } },
                    onClose = onClose,
                )
            }
        }
    }
}

/** Frame 15's snackbar: what was removed, and Undo while it lasts. */
@Composable
private fun UndoBar(
    text: String,
    enabled: Boolean,
    onUndo: () -> Unit,
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(8.dp))
            .padding(start = 16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
) {
    Text(text, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.weight(1f))
    TextButton(onClick = onUndo, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        Text("Undo", color = MaterialTheme.colorScheme.inversePrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Banner(
    text: String,
    error: Boolean,
) = Text(
    text,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.bodyMedium,
    modifier =
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(12.dp)
            .semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite },
)

@Composable
private fun Focus(
    model: SessionModel,
    focus: FocusModel,
    nowMs: Long,
    viewModel: SessionViewModel,
    symptomReads: SymptomReads?,
    onDetail: (String) -> Unit,
    onSwap: (String) -> Unit,
) {
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    Column(Modifier.fillMaxSize()) {
        Header(model, nowMs, viewModel)
        Strip(model)
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(FOCUS_REGION)
                    .pointerInput(model.currentIndex, model.exercises.size) {
                        val edge = with(density) { EDGE_GUARD.toPx() }
                        val swipe = with(density) { SWIPE.toPx() }
                        val pull = with(density) { PULL.toPx() }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val atTop = scroll.value == 0
                            val atEdge = down.position.x < edge || down.position.x > size.width - edge
                            var last = down.position
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                last = change.position
                                if (!change.pressed) break
                            }
                            val dx = last.x - down.position.x
                            val dy = last.y - down.position.y
                            if (!atEdge && abs(dx) > swipe && abs(dx) > abs(dy) * 1.5f) {
                                viewModel.move(if (dx < 0) 1 else -1)
                            } else if (dy > pull && atTop && abs(dy) > abs(dx) * 1.5f) {
                                viewModel.showList()
                            }
                        }
                    }.verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Exercise(model, focus, nowMs, viewModel, symptomReads, onDetail, onSwap)
        }
    }
}

@Composable
private fun Header(
    model: SessionModel,
    nowMs: Long,
    viewModel: SessionViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val position = model.currentIndex + 1
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        TextButton(onClick = viewModel::showList) {
            Icon(Icons.AutoMirrored.Rounded.ViewList, null, modifier = Modifier.size(18.dp))
            Text("$position of ${model.exercises.size}", modifier = Modifier.padding(start = 6.dp))
        }
        workoutClock(model.startedAt, nowMs)?.let {
            Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            val next = model.headings.getOrNull(position)
            TextButton(onClick = { viewModel.move(1) }, enabled = next != null) {
                Text(next?.let { "Next: $it" } ?: "Last exercise", maxLines = 1)
                if (next != null) Icon(Icons.Rounded.ChevronRight, null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun Strip(model: SessionModel) {
    val colors = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).semantics { },
    ) {
        model.exercises.indices.forEach { index ->
            val color =
                when {
                    index == model.currentIndex -> colors.primary
                    model.done[index] -> colors.onSurfaceVariant
                    else -> colors.outlineVariant
                }
            Box(Modifier.weight(1f).height(3.dp).background(color, RoundedCornerShape(2.dp)))
        }
    }
}

@Composable
private fun Exercise(
    model: SessionModel,
    focus: FocusModel,
    nowMs: Long,
    viewModel: SessionViewModel,
    symptomReads: SymptomReads?,
    onDetail: (String) -> Unit,
    onSwap: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val e = focus.exercise
    focus.eyebrow?.let { Overline(it) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            focus.heading,
            style = MaterialTheme.typography.headlineMedium,
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = "Open details") { onDetail(e.id) },
        )
        FilledTonalButton(onClick = { onSwap(e.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.SwapHoriz, null, modifier = Modifier.size(18.dp))
            Text("Swap", modifier = Modifier.padding(start = 6.dp))
        }
    }
    focus.reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
    focus.lastTime?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (symptomReads != null) FocusSymptomNote(symptomReads, e, viewModel.id, model.draft.performedOn)
    e.note?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    focus.superset?.let {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Link, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
    val live = focus.liveIndex?.let { e.sets[it] }
    when (e.kind) {
        LoggingKind.HOLD -> {
            HoldCard(focus, live, nowMs)
        }

        LoggingKind.STRENGTH -> {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                    .padding(16.dp),
            ) {
                LoadVisual(
                    focus.equipment,
                    live?.weightKg,
                    e.bodyweight,
                    focus.rack,
                    focus.rackOff,
                    model.unit,
                    perSide = live?.perSide == true,
                )
            }
        }

        // Cardio has no weight and no load picture.
        LoggingKind.CARDIO -> {}
    }
    Ledger(model, focus, viewModel)
    OutlinedButton(onClick = { viewModel.addSet(e.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
        Text("Add set", modifier = Modifier.padding(start = 8.dp))
    }
    focus.warmups?.let { warmups ->
        var warming by remember(e.id) { mutableStateOf(false) }
        OutlinedButton(onClick = { warming = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Add warm-ups")
        }
        if (warming) {
            WarmupSheet(
                focus.heading,
                warmups,
                focus.placeName,
                model.unit,
                onAdd = { viewModel.addWarmups(e.id, it) },
                onClose = { warming = false },
            )
        }
    }
}

@Composable
private fun FocusSymptomNote(
    reads: SymptomReads,
    exercise: SessionExercise,
    sessionId: String,
    performedOn: String,
) {
    val inputs by remember(reads) { reads.reminderInputs() }.collectAsStateWithLifecycle(initialValue = null)
    val reminder =
        remember(inputs, exercise.exerciseId, exercise.customName, sessionId, performedOn) {
            inputs?.let {
                val linked = ExerciseLinkable(exercise.exerciseId, exercise.customName)
                reminderFor(linked, it.entries, it.issues, sessionId, performedOn)
            }
        } ?: return

    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.tertiaryContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Rounded.Warning,
            contentDescription = null,
            tint = colors.onTertiaryContainer,
            modifier = Modifier.size(20.dp),
        )
        Text(
            formatReminderNote(reminder).removePrefix("⚠ "),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onTertiaryContainer,
        )
    }
}

@Composable
private fun HoldCard(
    focus: FocusModel,
    live: ExerciseSet?,
    nowMs: Long,
) {
    val colors = MaterialTheme.colorScheme
    val elapsed = elapsedSeconds(focus.hold, nowMs)
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer, RoundedCornerShape(16.dp))
                .padding(16.dp),
    ) {
        if (focus.hold != null && live != null) Overline("Holding · set ${live.setIndex + 1}")
        Text(formatClock(elapsed.toDouble()), style = MaterialTheme.typography.displayMedium, fontSize = 56.sp)
        focus.exercise.targetDurationSeconds?.let {
            Text(
                "Target ${formatClock(it.toDouble())}. Keeps counting with the screen locked.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Ledger(
    model: SessionModel,
    focus: FocusModel,
    viewModel: SessionViewModel,
) {
    val e = focus.exercise
    var openId by remember(e.id) { mutableStateOf<String?>(null) }
    var weightFor by remember(e.id) { mutableStateOf<String?>(null) }
    var optionsFor by remember(e.id) { mutableStateOf<String?>(null) }
    val liveId = focus.liveIndex?.let { e.sets[it].id }
    // One row open at a time: a logged set opened for a correction, else the live one.
    val open = openId?.takeIf { id -> e.sets.any { it.id == id } } ?: liveId
    Column(Modifier.fillMaxWidth()) {
        e.sets.forEachIndexed { index, set ->
            key(set.id) {
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val options = { optionsFor = set.id }
                if (set.id == open) {
                    OpenRow(set, set.id == liveId, focus, model, viewModel, options, { weightFor = set.id }) {
                        openId =
                            null
                    }
                } else {
                    ClosedRow(set, model.records[set.id], model.unit, options) { openId = set.id }
                }
            }
        }
    }
    weightFor?.let { id -> e.sets.firstOrNull { it.id == id } }?.let { set ->
        WeightSheet(
            WeightTarget(
                focus.heading,
                set.setIndex + 1,
                set.weightKg,
                e.kind,
                e.bodyweight,
                hands = if (focus.equipment == "dumbbell" && !set.perSide) 2 else 1,
            ),
            focus,
            model.unit,
            model.hidden,
            onHide = viewModel::hideToday,
            onShowAgain = viewModel::showAgain,
            onUse = { viewModel.setWeight(e.id, set.id, it) },
            onClose = { weightFor = null },
        )
    }
    optionsFor?.let { id -> e.sets.firstOrNull { it.id == id } }?.let { set ->
        SetSheet(
            focus.heading,
            set,
            equipment = focus.equipment,
            onPerSide = { perSide -> viewModel.changeSet(e.id, set.id) { it.copy(perSide = perSide) } },
            onType = { viewModel.setType(e.id, set.id, it) },
            onNote = { viewModel.setNote(e.id, set.id, it) },
            onClose = { optionsFor = null },
        )
    }
}

/** The set's number, or its type's letter, opening the set sheet (frame 09). */
@Composable
private fun Index(
    set: ExerciseSet,
    onOptions: () -> Unit,
) {
    val glyph = setTypeOf(set.setType).glyph
    TextButton(
        onClick = onOptions,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(48.dp).semantics { contentDescription = "Set ${set.setIndex + 1} options" },
    ) {
        Text(
            glyph ?: "${set.setIndex + 1}",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (glyph == null) FontWeight.Normal else FontWeight.SemiBold,
            color =
                if (glyph ==
                    null
                ) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
        )
    }
}

@Composable
private fun ClosedRow(
    set: ExerciseSet,
    record: RecordBest?,
    unit: WeightUnit,
    onOptions: () -> Unit,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val summary = ledgerSummary(set, unit)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 8.dp),
    ) {
        Index(set, onOptions)
        Text(
            summary,
            color = if (set.completed) colors.onSurface else colors.onSurfaceVariant,
            modifier =
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClick = onOpen)
                    .semantics { contentDescription = "Edit set ${set.setIndex + 1}: $summary" }
                    .padding(vertical = 12.dp),
        )
        set.rir?.let { Text("RIR ${jsString(it)}", style = MaterialTheme.typography.bodySmall) }
        set.rpe?.let { Text("RPE ${jsString(it)}", style = MaterialTheme.typography.bodySmall) }
        val logged = if (record != null) "Logged, record" else "Logged"
        if (set.completed) Icon(Icons.Rounded.Check, logged, tint = colors.primary)
    }
    record?.let { best ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 48.dp, bottom = 8.dp),
        ) {
            Icon(Icons.Rounded.EmojiEvents, null, tint = colors.tertiary, modifier = Modifier.size(16.dp))
            Text(
                "Record · ${recordLabel(best.type)} ${formatRecordValue(RecordHit(best.type, best.value), unit)}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.tertiary,
            )
        }
    }
}

/** Frame 18's line after a record, read out as the PWA's sentence; it goes after five seconds. */
@Composable
private fun RecordBanner(
    note: RecordNote,
    unit: WeightUnit,
) {
    val spoken = recordSpoken(note.name, note.best, unit)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(12.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription = spoken
                    liveRegion = LiveRegionMode.Polite
                },
    ) {
        Icon(Icons.Rounded.EmojiEvents, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
        // The sentence above is what is read; the shorthand is for the eye.
        Text(
            recordStatus(note.name, note.best, unit),
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { hideFromAccessibility() },
        )
    }
}

@Composable
private fun OpenRow(
    set: ExerciseSet,
    live: Boolean,
    focus: FocusModel,
    model: SessionModel,
    viewModel: SessionViewModel,
    onOptions: () -> Unit,
    onWeight: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val e = focus.exercise
    val change = { patch: (ExerciseSet) -> ExerciseSet -> viewModel.changeSet(e.id, set.id, patch) }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    if (live) colors.primaryContainer.copy(alpha = 0.35f) else colors.surfaceContainer,
                    RoundedCornerShape(12.dp),
                ).padding(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
        ) {
            Index(set, onOptions)
            when {
                e.kind == LoggingKind.STRENGTH -> {
                    StrengthFields(set, e.bodyweight, focus.equipment, model, onWeight, change)
                }

                e.kind == LoggingKind.CARDIO -> {
                    CardioFields(set, change)
                }

                // A running hold is timed by Start and Stop; a held set opened for a correction takes a time.
                live -> {
                    Text(
                        if (focus.hold !=
                            null
                        ) {
                            "running…"
                        } else {
                            ledgerSummary(set, model.unit)
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                else -> {
                    NumberField(
                        "time",
                        set.durationSeconds?.let {
                            formatClock(it.toDouble())
                        },
                        Modifier.weight(1f),
                        KeyboardType.Text,
                    ) { text ->
                        change { it.copy(durationSeconds = secondsOf(text)) }
                    }
                }
            }
            if (set.completed) Icon(Icons.Rounded.Check, "Logged", tint = colors.primary)
        }
        if (!live) {
            TextButton(
                onClick = onClose,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Close set ${set.setIndex + 1}") }
        }
    }
}

@Composable
private fun RowScope.StrengthFields(
    set: ExerciseSet,
    bodyweight: Boolean,
    equipment: String?,
    model: SessionModel,
    onWeight: () -> Unit,
    change: ((ExerciseSet) -> ExerciseSet) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val figure =
        set.weightKg?.let {
            val weight = formatWeight(it, model.unit, signed = bodyweight)
            when {
                equipment != "dumbbell" -> weight
                set.perSide -> "$weight each hand"
                else -> "$weight total"
            }
        } ?: "Add weight"
    Column(
        Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onWeight)
            .semantics(mergeDescendants = true) {
                contentDescription = "${if (bodyweight) "Added weight" else "Weight"}: $figure"
            },
    ) {
        Text(
            set.weightKg?.let { jsString(toDisplay(it, model.unit)) } ?: "—",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(model.unit.label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
    NumberField("Reps", set.reps?.toString(), Modifier.weight(1f), KeyboardType.Number) { text ->
        change { it.copy(reps = wholeOf(text)) }
    }
    if (model.effort && set.rpe == null) {
        NumberField("RIR · reps in reserve", set.rir?.let(::jsString), Modifier.weight(1f)) { text ->
            change { it.copy(rir = decimalOf(text)) }
        }
    }
    if (model.effort && set.rir == null) {
        NumberField("RPE", set.rpe?.let(::jsString), Modifier.weight(1f)) { text ->
            change { it.copy(rpe = decimalOf(text)) }
        }
    }
}

@Composable
private fun RowScope.CardioFields(
    set: ExerciseSet,
    change: ((ExerciseSet) -> ExerciseSet) -> Unit,
) {
    NumberField(
        "time",
        set.durationSeconds?.let {
            formatClock(it.toDouble())
        },
        Modifier.weight(1f),
        KeyboardType.Text,
    ) { text ->
        change { it.copy(durationSeconds = secondsOf(text)) }
    }
    NumberField("km", set.distanceKm?.let(::jsString), Modifier.weight(1f)) { text ->
        change { it.copy(distanceKm = decimalOf(text)) }
    }
    NumberField("rpm", set.rpm?.toString(), Modifier.weight(1f), KeyboardType.Number) { text ->
        change { it.copy(rpm = wholeOf(text)) }
    }
}

/** A field holding its own text, so a value the draft cannot hold yet ("1:") is not snatched back. */
@Composable
private fun NumberField(
    label: String,
    stored: String?,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Decimal,
    onText: (String) -> Unit,
) {
    var text by remember(label) { mutableStateOf(stored.orEmpty()) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onText(it)
        },
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier,
    )
}

@Composable
private fun Footer(
    primary: Primary,
    nowMs: Long,
    viewModel: SessionViewModel,
) {
    val haptics = LocalHapticFeedback.current
    val (label, icon) =
        when (primary) {
            is Primary.LogSet -> {
                primary.label to Icons.Rounded.Check
            }

            is Primary.StartHold -> {
                primary.label to Icons.Rounded.PlayArrow
            }

            is Primary.StopHold -> {
                "Stop at ${formatClock(((nowMs - primary.startedAt) / 1000).coerceAtLeast(0).toDouble())}" to
                    Icons.Rounded.Stop
            }

            is Primary.Next -> {
                primary.label to Icons.Rounded.ChevronRight
            }

            is Primary.Back -> {
                primary.label to null
            }

            Primary.Complete -> {
                "Complete session" to Icons.Rounded.Flag
            }
        }
    val confirms = primary is Primary.LogSet || primary is Primary.StartHold || primary is Primary.StopHold
    Surface(tonalElevation = 3.dp) {
        Button(
            onClick = {
                if (confirms) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                viewModel.primary()
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 56.dp),
        ) {
            icon?.let { Icon(it, null, modifier = Modifier.size(18.dp)) }
            Text(label, modifier = Modifier.padding(start = 8.dp))
        }
    }
}
