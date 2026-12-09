package com.reprise.app.symptom

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.reprise.core.MirrorRow
import com.reprise.core.formatIsoDay
import com.reprise.core.symptom.regionLabel
import com.reprise.core.text
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

@Composable
internal fun DiaryIssueRow(
    issue: MirrorRow,
    resolved: Boolean,
    onToggle: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val title = issue.data.text("title").orEmpty()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 24.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            issue.data.text("bodyRegion")?.let { DiaryMutedText(regionLabel(it)) }
        }
        TextButton(onClick = { onToggle(issue.id) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
            Text(if (resolved) "Reopen issue" else "Close issue")
        }
        DiaryMenu("More for $title") { dismiss ->
            DeleteMenuItem("Delete issue") {
                dismiss()
                onDelete(issue.id)
            }
        }
    }
}

@Composable
internal fun ResolvedIssuesButton(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(
                role = Role.Button,
                onClickLabel = if (expanded) "Collapse resolved issues" else "Expand resolved issues",
                onClick = onClick,
            ).padding(start = 24.dp, end = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DiaryMutedText("Resolved issues ($count)")
        Icon(
            if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
        )
    }
}

@Composable
internal fun DiaryEntryRow(
    entry: MirrorRow,
    issueTitle: String?,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val region = regionLabel(entry.data.text("bodyRegion").orEmpty())
    val day = formatIsoDay(entry.data.text("occurredOn").orEmpty())
    val label = "$region · $day"
    val severity = (entry.data["severity"] as? JsonPrimitive)?.intOrNull
    Row(Modifier.fillMaxWidth().padding(end = 4.dp)) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "Edit $label") { onEdit(entry.id) }
                .padding(start = 24.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (severity != null) SeverityBadge(severity)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(region, style = MaterialTheme.typography.titleMedium)
                if (severity != null) DiaryMutedText("Severity $severity/10")
                entry.data.text("description")?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                issueTitle?.let { DiaryMutedText(it) }
            }
        }
        DiaryMenu("More for $label", Modifier.padding(top = 8.dp)) { dismiss ->
            Text(
                label,
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            DropdownMenuItem(
                text = { Text("Edit") },
                onClick = {
                    dismiss()
                    onEdit(entry.id)
                },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            DeleteMenuItem("Delete symptom") {
                dismiss()
                onDelete(entry.id)
            }
        }
    }
}

@Composable
private fun SeverityBadge(severity: Int) {
    val colors = MaterialTheme.colorScheme
    val high = severity >= 4
    Surface(
        modifier = Modifier.size(44.dp).clearAndSetSemantics {},
        shape = RoundedCornerShape(12.dp),
        color = if (high) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (high) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                severity.toString(),
                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DiaryMenu(
    description: String,
    modifier: Modifier = Modifier,
    content: @Composable (() -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(Icons.Rounded.MoreVert, contentDescription = description)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
private fun DeleteMenuItem(
    label: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(label, color = MaterialTheme.colorScheme.error) },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@Composable
internal fun DiaryMutedText(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}
