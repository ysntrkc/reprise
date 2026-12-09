package com.reprise.app.routine

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

@Composable
internal fun RoutineEditorMenu(
    archived: Boolean,
    enabled: Boolean,
    online: Boolean,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val choose = { action: () -> Unit ->
        open = false
        action()
    }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) { Icon(Icons.Rounded.MoreVert, "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            RoutineMenuItem("Duplicate", Icons.Rounded.ContentCopy, enabled) { choose(onDuplicate) }
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Share")
                        if (!online) Text("Sharing needs a connection", style = MaterialTheme.typography.bodySmall)
                    }
                },
                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                enabled = enabled && online,
                onClick = { choose(onShare) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            val archive = if (archived) "Unarchive" else "Archive"
            val icon = if (archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive
            RoutineMenuItem(archive, icon, enabled) { choose(onArchive) }
            HorizontalDivider()
            RoutineMenuItem("Delete…", Icons.Rounded.Delete, enabled, destructive = true) { choose(onDelete) }
        }
    }
}

@Composable
private fun RoutineMenuItem(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val color = if (destructive && enabled) MaterialTheme.colorScheme.error else Color.Unspecified
    DropdownMenuItem(
        text = { Text(label, color = color) },
        leadingIcon = { Icon(icon, null, tint = if (color == Color.Unspecified) LocalContentColor.current else color) },
        enabled = enabled,
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

internal enum class RoutineEditorDialog { DISCARD, DELETE }

@Composable
internal fun RoutineEditorDialogs(
    editor: RoutineEditorViewModel,
    dialog: RoutineEditorDialog?,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
) {
    val pending = editor.pendingDraft
    if (pending != null) {
        val changed = pending.basedOnVersion != editor.basedOnVersion
        val error = editor.error
        val draftError = editor.draftError
        AlertDialog(
            onDismissRequest = { editor.leave(onBack) },
            icon = { Icon(Icons.Rounded.Restore, null) },
            title = { Text("Restore unsaved changes?") },
            text =
                if (changed || error != null || draftError != null) {
                    {
                        Column {
                            if (changed) {
                                Text(
                                    "The routine changed since these edits. " +
                                        "Saving the restored draft will check its original version.",
                                )
                            }
                            draftError?.let { EditorError(it) }
                            error?.let { EditorError(it) }
                        }
                    }
                } else {
                    null
                },
            dismissButton = {
                TextButton(onClick = { editor.discardDraft() }, enabled = !editor.busy) { Text("Discard") }
            },
            confirmButton = {
                TextButton(onClick = editor::restoreDraft, enabled = !editor.busy) { Text("Restore") }
            },
        )
        return
    }
    when (dialog ?: return) {
        RoutineEditorDialog.DISCARD -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Discard changes?") },
                text = { Text("Your edits to ${editor.routineName} have not been saved.") },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Keep editing") } },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDismiss()
                            editor.discardDraft(onBack)
                        },
                    ) { Text("Discard") }
                },
            )
        }

        RoutineEditorDialog.DELETE -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Delete this routine?") },
                text = { Text("Sessions you logged from ${editor.routineName} stay in History.") },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDismiss()
                            editor.delete(onBack)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete routine") }
                },
            )
        }
    }
}
