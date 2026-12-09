package com.reprise.app.symptom

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.rememberViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reprise.app.session.screen.DayPicker
import com.reprise.core.formatIsoDay
import com.reprise.core.parseIsoDate
import com.reprise.core.symptom.SymptomPrefill
import com.reprise.core.symptom.regionLabel
import com.reprise.core.text

private enum class EditorPicker { DATE, REGION, SESSION, EXERCISE, ISSUE, ISSUE_REGION }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SymptomEditorScreen(
    model: SymptomEditorViewModel,
    editing: Boolean,
    onBack: () -> Unit,
) {
    val draft by model.draft.collectAsStateWithLifecycle()
    val saving = draft?.saving == true
    BackHandler(enabled = saving) {}
    Scaffold(
        modifier = Modifier.imePadding(),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(if (editing) "Edit symptom" else "Add symptom", Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(
                        enabled = !saving,
                        onClick = onBack,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) { Icon(Icons.Rounded.Close, contentDescription = "Back to symptom diary") }
                },
            )
        },
    ) { padding ->
        SymptomForm(model, onSaved = { onBack() }, onCancel = onBack, modifier = Modifier.padding(padding))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecordSymptomSheet(
    prefill: SymptomPrefill,
    create: (SymptomPrefill) -> SymptomEditorViewModel,
    onClose: () -> Unit,
) {
    val owner = rememberViewModelStoreOwner()
    val model = viewModel(viewModelStoreOwner = owner) { create(prefill) }
    val draft by model.draft.collectAsStateWithLifecycle()
    val saving = draft?.saving == true
    val dismiss = { if (model.draft.value?.saving != true) onClose() }
    val title = "Record symptom"
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState =
            rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || model.draft.value?.saving != true },
            ),
        sheetGesturesEnabled = !saving,
    ) {
        Column(Modifier.fillMaxSize().semantics { paneTitle = title }) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                IconButton(
                    onClick = dismiss,
                    enabled = !saving,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close")
                }
            }
            SymptomForm(model, onSaved = { onClose() }, onCancel = dismiss, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
internal fun SymptomForm(
    model: SymptomEditorViewModel,
    onSaved: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft by model.draft.collectAsStateWithLifecycle()
    val missing by model.missing.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.load() }
    val current = draft
    if (current == null) {
        if (missing) {
            Text("Symptom not found.", modifier.padding(16.dp))
        } else {
            CircularProgressIndicator(modifier.padding(16.dp))
        }
        return
    }
    LaunchedEffect(current.savedId) { current.savedId?.let(onSaved) }
    val choices by model.choices.collectAsStateWithLifecycle(initialValue = SymptomChoices())
    var picker by rememberSaveable { mutableStateOf<EditorPicker?>(null) }
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    val openPicker: (EditorPicker) -> Unit = {
        focus.clearFocus()
        picker = it
    }
    val firstError =
        current.errors.keys
            .firstOrNull()
            ?.let(fieldKeys::indexOf) ?: -1
    LaunchedEffect(current.errors) {
        if (firstError >= 0) list.animateScrollToItem(firstError)
    }
    Column(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).testTag("symptom-fields"),
            state = list,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            symptomFields(current, model, onPicker = openPicker)
            linkFields(current, choices, model, onPicker = openPicker)
        }
        SymptomFormFooter(current, onCancel, model::submit)
    }
    picker?.let { selected -> EditorPickerContent(selected, current, choices, model, onDismiss = { picker = null }) }
}

// In the same order as the lazy items so submission can bring the first invalid field into view.
private val fieldKeys =
    listOf(
        "occurredOn",
        "bodyRegion",
        "severity",
        "description",
        "",
        "relatedSessionId",
        "relatedExerciseId",
        "customExerciseName",
        "issueId",
        "issue.title",
        "issue.bodyRegion",
    )

private fun LazyListScope.symptomFields(
    draft: SymptomDraft,
    model: SymptomEditorViewModel,
    onPicker: (EditorPicker) -> Unit,
) {
    val entry = draft.entry
    item {
        PickerField(
            "Date",
            entry.occurredOn?.let(::formatIsoDay).orEmpty(),
            draft.errors["occurredOn"],
            enabled = !draft.saving,
            icon = Icons.Rounded.DateRange,
        ) { onPicker(EditorPicker.DATE) }
    }
    item {
        PickerField(
            "Body region",
            entry.bodyRegion?.let(::regionLabel) ?: "Choose a region",
            draft.errors["bodyRegion"],
            enabled = !draft.saving,
        ) { onPicker(EditorPicker.REGION) }
    }
    item { SeverityField(entry.severity ?: 0, draft.errors["severity"], !draft.saving, model::stepSeverity) }
    item {
        val description = entry.description.orEmpty()
        OutlinedTextField(
            value = description,
            onValueChange = model::setDescription,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Description") },
            minLines = 3,
            maxLines = 5,
            isError = draft.errors["description"] != null,
            enabled = !draft.saving,
            supportingText = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    draft.errors["description"]?.let { FieldError(it, Modifier.weight(1f)) }
                    Text("${description.length} / $DESCRIPTION_MAX")
                }
            },
        )
    }
}

private fun LazyListScope.linkFields(
    draft: SymptomDraft,
    choices: SymptomChoices,
    model: SymptomEditorViewModel,
    onPicker: (EditorPicker) -> Unit,
) {
    val entry = draft.entry
    item { DiaryMutedText("Links · optional", Modifier.semantics { heading() }) }
    item {
        PickerField(
            "Session",
            linkLabel(entry.relatedSessionId, choices.sessions, "Previously linked session"),
            draft.errors["relatedSessionId"],
            enabled = !draft.saving,
        ) { onPicker(EditorPicker.SESSION) }
    }
    item {
        PickerField(
            "Exercise",
            linkLabel(entry.relatedExerciseId, choices.exercises, "Previously linked exercise"),
            draft.errors["relatedExerciseId"],
            enabled = !draft.saving && entry.customExerciseName.isNullOrEmpty(),
        ) {
            onPicker(EditorPicker.EXERCISE)
        }
    }
    item {
        EditorTextField(
            "Exercise name",
            entry.customExerciseName.orEmpty(),
            model::setExerciseName,
            draft.errors["customExerciseName"],
            enabled = !draft.saving && entry.relatedExerciseId == null,
            support = "For an exercise not in the list. Clear Exercise to type one.",
        )
    }
    item {
        val issueId = entry.issueId
        val available = choices.issues.open + choices.issues.resolved
        val issueLabel =
            when {
                draft.newIssue -> "New issue"
                issueId == null -> "None"
                else -> available.firstOrNull { it.id == issueId }?.data?.text("title") ?: "Deleted issue"
            }
        PickerField(
            "Issue",
            issueLabel,
            draft.errors["issueId"],
            enabled = !draft.saving,
        ) { onPicker(EditorPicker.ISSUE) }
    }
    if (draft.newIssue) {
        item {
            EditorTextField(
                "New issue title",
                draft.issueTitle,
                model::setIssueTitle,
                draft.errors["issue.title"],
                enabled = !draft.saving,
            )
        }
        item {
            PickerField(
                "New issue region",
                draft.issueRegion?.let(::regionLabel) ?: "No region",
                draft.errors["issue.bodyRegion"],
                enabled = !draft.saving,
            ) { onPicker(EditorPicker.ISSUE_REGION) }
        }
    }
}

@Composable
private fun EditorPickerContent(
    picker: EditorPicker,
    draft: SymptomDraft,
    choices: SymptomChoices,
    model: SymptomEditorViewModel,
    onDismiss: () -> Unit,
) {
    val entry = draft.entry
    when (picker) {
        EditorPicker.DATE -> {
            val today = model.today
            val day = entry.occurredOn?.takeIf { parseIsoDate(it) != null }
            DayPicker(day, day ?: today, onPick = model::setDate, latest = today, onClose = onDismiss)
        }

        EditorPicker.REGION -> {
            RegionPickerSheet(entry.bodyRegion, onDismiss, model::setRegion)
        }

        EditorPicker.SESSION -> {
            LinkPickerSheet(
                "Session",
                choices.sessions,
                entry.relatedSessionId,
                "Previously linked session",
                onDismiss,
                model::setSession,
            )
        }

        EditorPicker.EXERCISE -> {
            LinkPickerSheet(
                "Exercise",
                choices.exercises,
                entry.relatedExerciseId,
                "Previously linked exercise",
                onDismiss,
                model::setExercise,
            )
        }

        EditorPicker.ISSUE -> {
            IssuePickerSheet(
                choices.issues.open + choices.issues.resolved.filter { it.id == entry.issueId },
                if (draft.newIssue) NEW_ISSUE_OPTION else entry.issueId,
                onDismiss,
                onSelect = { model.selectIssue(it, newIssue = it == NEW_ISSUE_OPTION) },
                allowNew = true,
            )
        }

        EditorPicker.ISSUE_REGION -> {
            RegionPickerSheet(
                draft.issueRegion,
                onDismiss,
                model::setIssueRegion,
                emptyLabel = "No region",
                title = "New issue region",
            )
        }
    }
}

private fun linkLabel(
    id: String?,
    options: List<Pair<String, String>>,
    missing: String,
) = if (id == null) "None" else options.firstOrNull { it.first == id }?.second ?: missing

@Composable
private fun LinkPickerSheet(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    missing: String,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    val current = selected?.takeUnless { id -> options.any { it.first == id } }?.let { it to missing }
    SymptomPickerSheet(title, listOf(null to "None") + listOfNotNull(current) + options, selected, onDismiss, onSelect)
}

@Composable
private fun SymptomFormFooter(
    draft: SymptomDraft,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    HorizontalDivider()
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        draft.saveError?.let { FieldError(it) }
        draft.errors
            .filterKeys { it !in fieldKeys }
            .values
            .distinct()
            .forEach { FieldError(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCancel, enabled = !draft.saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
            Button(
                onClick = onSave,
                enabled = !draft.saving && draft.savedId == null,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Save symptom") }
        }
    }
}

@Composable
private fun PickerField(
    label: String,
    value: String,
    message: String?,
    enabled: Boolean,
    icon: ImageVector = Icons.Rounded.ArrowDropDown,
    onClick: () -> Unit,
) {
    Column {
        OutlinedCard(
            onClick = onClick,
            enabled = enabled,
            modifier =
                Modifier.fillMaxWidth().heightIn(min = 56.dp).semantics {
                    contentDescription = label
                    role = Role.Button
                    message?.let { error(it) }
                },
        ) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
                Icon(icon, contentDescription = null)
            }
        }
        message?.let { FieldError(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
    }
}

@Composable
private fun EditorTextField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    message: String?,
    enabled: Boolean,
    support: String? = null,
) {
    val supporting =
        if (message != null || support != null) {
            @Composable {
                Column {
                    message?.let { FieldError(it) }
                    support?.let { Text(it) }
                }
            }
        } else {
            null
        }
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        isError = message != null,
        supportingText = supporting,
        singleLine = true,
    )
}

@Composable
private fun SeverityField(
    severity: Int,
    message: String?,
    enabled: Boolean,
    onStep: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        DiaryMutedText("Severity")
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 104.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onStep(-1) },
                    enabled = enabled && severity > 0,
                    modifier = Modifier.size(64.dp),
                ) {
                    Icon(Icons.Rounded.Remove, contentDescription = "Lower severity")
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier =
                        Modifier.semantics(mergeDescendants = true) {
                            contentDescription = "Severity"
                            liveRegion = LiveRegionMode.Polite
                        },
                ) {
                    Text(
                        severity.toString(),
                        style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                    )
                    DiaryMutedText("of 10")
                }
                IconButton(
                    onClick = { onStep(1) },
                    enabled = enabled && severity < 10,
                    modifier = Modifier.size(64.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Raise severity")
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DiaryMutedText("0 none")
            DiaryMutedText("10 worst")
        }
        message?.let { FieldError(it) }
    }
}

@Composable
private fun FieldError(
    message: String,
    modifier: Modifier = Modifier,
) {
    Text(
        message,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
}
