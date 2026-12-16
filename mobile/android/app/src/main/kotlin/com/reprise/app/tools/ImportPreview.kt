package com.reprise.app.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.core.api.model.ImportPreviewResponse
import com.reprise.core.api.model.NameDecision
import com.reprise.core.api.model.UnresolvedName
import kotlin.math.roundToInt

@Composable
internal fun ImportPreview(
    preview: ImportPreviewResponse,
    model: ExportImportViewModel,
    enabled: Boolean,
) {
    val previewSummary = remember { BringIntoViewRequester() }
    LaunchedEffect(preview) {
        if (!preview.columns.isNullOrEmpty()) previewSummary.bringIntoView()
    }
    ToolCard {
        model.filename?.let { ToolHeading(it) }
        Text("${preview.profile} file · ${preview.rowCount ?: 0} rows", Modifier.bringIntoViewRequester(previewSummary))
        if (preview.foreign == true) {
            ToolCaption("Mapped columns: ${preview.mappedColumns.orEmpty().joinToString().ifEmpty { "None" }}")
            ToolCaption("Ignored columns: ${preview.ignoredColumns.orEmpty().joinToString().ifEmpty { "None" }}")
        }
        if (model.result == null && !preview.columns.isNullOrEmpty()) {
            OutlinedButton(onClick = model::editColumnMap, modifier = ToolTarget, enabled = enabled) {
                Text("Edit column map")
            }
        }
    }
    val problems = preview.problems.orEmpty()
    if (problems.isNotEmpty()) {
        ToolCard {
            ToolHeading("Problems found")
            problems.forEach { ToolNotice("Line ${it.line}: ${it.message}") }
        }
    }
    val notices = preview.notices.orEmpty()
    if (notices.isNotEmpty()) {
        ToolCard {
            ToolHeading("What the import will do")
            notices.forEach { ToolCaption(listOfNotNull(it.performedOn, it.message).joinToString(": ")) }
        }
    }
    preview.unresolvedNames.orEmpty().forEach { UnresolvedExercise(it, model, enabled) }
    if (preview.unresolvedNames.orEmpty().any { it.name !in model.decisions }) {
        ToolCaption("Choose what to do with every unresolved exercise name.")
    }
    Button(
        onClick = model::confirm,
        enabled = enabled && model.ready,
        modifier = ToolTarget.fillMaxWidth(),
    ) { Text(if (model.busy) "Importing…" else "Import history") }
    model.result?.let {
        Text(
            "Created ${it.created ?: 0} · Updated ${it.updated ?: 0} · Skipped ${it.skipped ?: 0}. The sessions are in History.",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun UnresolvedExercise(
    unresolved: UnresolvedName,
    model: ExportImportViewModel,
    enabled: Boolean,
) {
    val name = unresolved.name ?: return
    ToolCard {
        ToolHeading(name)
        Column(Modifier.selectableGroup()) {
            unresolved.suggestions.orEmpty().forEach { suggestion ->
                val id = suggestion.exerciseId ?: return@forEach
                val label = suggestion.name ?: return@forEach
                val match = suggestion.confidence?.let { " (${(it * 100).roundToInt()}% match)" }.orEmpty()
                Decision(
                    "Link to $label$match",
                    "Link $name to $label",
                    NameDecision(name, NameDecision.Action.LINK, id),
                    model,
                    enabled,
                )
            }
            Decision(
                "Create as a custom exercise",
                "Create $name as a custom exercise",
                NameDecision(name, NameDecision.Action.CREATE),
                model,
                enabled,
            )
            Decision("Skip", "Skip $name", NameDecision(name, NameDecision.Action.SKIP), model, enabled)
        }
    }
}

@Composable
private fun Decision(
    label: String,
    description: String,
    decision: NameDecision,
    model: ExportImportViewModel,
    enabled: Boolean,
) {
    val selected = model.decisions[decision.name] == decision
    val active = enabled && model.result == null
    Row(
        ToolTarget
            .fillMaxWidth()
            .selectable(
                selected,
                enabled = active,
                role = Role.RadioButton,
                onClick = { model.chooseDecision(decision) },
            ).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null, enabled = active)
        Text(label, Modifier.padding(start = 8.dp))
    }
}
