package com.reprise.app.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline

/** The rows of Settings' More section, in the PWA's order. */
enum class MoreRow { REMINDERS, PLACES, EXPORT, DATA, TOKENS, ASSISTANTS, INVITES }

/** What the section shows: the role, the cached schedule's line and the counts last read online. */
data class MoreState(
    val admin: Boolean,
    val reminders: String?,
    val counts: MoreCounts,
)

private data class MoreEntry(
    val row: MoreRow,
    val icon: ImageVector,
    val title: String,
    val detail: String?,
    val badge: Boolean = false,
)

private fun entries(state: MoreState): List<MoreEntry> {
    val counts = state.counts
    val rows =
        listOf(
            MoreEntry(MoreRow.REMINDERS, Icons.Rounded.Notifications, "Reminders", state.reminders),
            MoreEntry(
                MoreRow.PLACES,
                Icons.Rounded.LocationOn,
                "Places and equipment",
                "Where you train · racks and plates",
            ),
            MoreEntry(MoreRow.EXPORT, Icons.Rounded.SwapVert, "Export and import", "CSV, JSON, PDF · bring history in"),
            MoreEntry(
                MoreRow.DATA,
                Icons.Rounded.FolderZip,
                "Your data and account",
                "Download an archive · delete account",
            ),
            MoreEntry(MoreRow.TOKENS, Icons.Rounded.Key, "API tokens", counts.tokens?.let { "$it active" }),
            MoreEntry(
                MoreRow.ASSISTANTS,
                Icons.Rounded.SmartToy,
                "AI assistants",
                counts.assistants?.let { "$it connected" },
            ),
        )
    // Last, and only for an administrator: the PWA keeps it in its Account box, which the app has no room for.
    val invites =
        MoreEntry(
            MoreRow.INVITES,
            Icons.Rounded.PersonAdd,
            "Invites",
            counts.pendingInvites?.let { "$it pending" },
            badge = true,
        )
    return if (state.admin) rows + invites else rows
}

/** Frame 11. */
@Composable
internal fun MoreSection(
    state: MoreState,
    onOpen: (MoreRow) -> Unit,
) {
    Column {
        Overline("More", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        entries(state).forEach { entry ->
            MoreItem(entry) { onOpen(entry.row) }
        }
    }
}

@Composable
private fun MoreItem(
    entry: MoreEntry,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(8.dp),
    ) {
        Icon(entry.icon, null, tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.title, style = MaterialTheme.typography.bodyLarge)
                if (entry.badge) {
                    Surface(shape = RoundedCornerShape(8.dp), color = colors.secondaryContainer) {
                        Text(
                            "Admin",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            entry.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant) }
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
    }
}
