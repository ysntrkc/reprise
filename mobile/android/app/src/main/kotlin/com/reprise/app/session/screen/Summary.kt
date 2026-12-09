package com.reprise.app.session.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionSummary
import com.reprise.core.session.formatDuration
import com.reprise.core.units.formatTonnage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

/**
 * Frame 19: a completed session, read only. The PWA's completed strip, its `SessionSummary` and the
 * exercises in shorthand. [note] is the session note, when it has one.
 */
@Composable
fun CompletedSummary(
    model: SessionModel,
    nowMs: Long,
    viewModel: SessionViewModel,
    onLine: (SessionExercise) -> Unit,
    onDeleted: () -> Unit,
    onSaveRoutine: (() -> Unit)?,
    onUpdateRoutine: (() -> Unit)?,
    onRecordSymptom: (() -> Unit)? = null,
    note: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val summary = model.summary ?: return
    var confirming by remember { mutableStateOf(false) }
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CheckCircle, null, tint = colors.primary)
            Text(
                completedLine(model.completedAt, Instant.ofEpochMilli(nowMs), ZoneId.systemDefault()),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            if (model.canReopen) {
                TextButton(onClick = viewModel::reopen, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reopen") }
            }
        }
        Totals(model, summary)
        Records(model, summary)
        Versus(model, summary)
        note()
        Column {
            model.exercises.forEachIndexed { index, e ->
                if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                Line(model.headings[index], exerciseShorthand(e, model.unit)) { onLine(e) }
            }
        }
        if (onUpdateRoutine != null) {
            OutlinedButton(onClick = onUpdateRoutine, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Update ${model.title}")
            }
        }
        if (onSaveRoutine != null) {
            OutlinedButton(onClick = onSaveRoutine, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Save as routine")
            }
        }
        if (onRecordSymptom != null) RecordSessionSymptomButton(onRecordSymptom)
        Text(
            "Read-only. Reopen is offered for 48 hours after completing.",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
        TextButton(
            onClick = { confirming = true },
            colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
            modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(18.dp))
            Text("Delete session", modifier = Modifier.padding(start = 8.dp))
        }
    }
    if (confirming) DeleteDialog(onDismiss = { confirming = false }) { viewModel.delete(onDeleted) }
}

private fun nameOf(
    model: SessionModel,
    exerciseId: String,
) = model.catalogue[exerciseId]?.name ?: "Exercise"

@Composable
private fun Totals(
    model: SessionModel,
    summary: SessionSummary,
) = Row(Modifier.fillMaxWidth()) {
    listOf(
        "Time" to (formatDuration(summary.durationSeconds) ?: "—"),
        "Working sets" to "${summary.workingSets}",
        "Volume" to formatTonnage(summary.volumeKg, model.unit),
    ).forEach { (label, value) ->
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun Section(title: String) =
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { heading() },
    )

@Composable
private fun Records(
    model: SessionModel,
    summary: SessionSummary,
) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Section("Records")
    if (summary.records.isEmpty()) {
        Text("No new records this time.", style = MaterialTheme.typography.bodyMedium)
    }
    summary.records.forEach { record ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                Icons.Rounded.EmojiEvents,
                null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                summaryRecordLine(nameOf(model, record.exerciseId), record, model.unit),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Against the last session of the same routine; nothing when the session follows none. */
@Composable
private fun Versus(
    model: SessionModel,
    summary: SessionSummary,
) {
    val rows = summary.versusLast ?: return
    val previous = summary.previousPerformedOn
    if (previous != null && rows.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Section(
            previous?.let { "vs last ${model.title}, ${DAY_MONTH.format(LocalDate.parse(it))}" }
                ?: "vs last ${model.title}",
        )
        if (previous == null) {
            Text(
                "Your first ${model.title}. Next time you’ll see how it compares.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        rows.takeIf { previous != null }?.forEach { row ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(
                    nameOf(model, row.exerciseId),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    row.change,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color =
                        if (row.change ==
                            "Same"
                        ) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                )
            }
        }
    }
}

/** An exercise's line; it opens the detail sheet, read only. */
@Composable
private fun Line(
    name: String,
    shorthand: String,
    onClick: () -> Unit,
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    modifier =
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Open details", onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp),
) {
    Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
    Text(shorthand, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
