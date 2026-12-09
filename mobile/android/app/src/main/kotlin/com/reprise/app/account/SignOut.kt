package com.reprise.app.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.Notice
import com.reprise.app.settings.Failure

/**
 * Sign-out with unsent work: the PWA's `SignOutControl` sheet as a dialog. Online, "Sync now" is the
 * likely intent; offline, a sync that cannot run would be a false promise, so the destructive
 * choice stands alone. Cancel is never disabled: it destroys nothing.
 */
@Composable
fun SignOutDialog(
    unsent: Int,
    online: Boolean,
    busy: Boolean,
    failure: Failure?,
    onSync: () -> Unit,
    onSignOutAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Sign out?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Notice(Icons.Rounded.Warning, isError = true) {
                    Text(
                        "Signing out deletes everything on this device, including $unsent unsent " +
                            "change${if (unsent == 1) "" else "s"}. This cannot be undone.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                failure?.let {
                    Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
                        Text(it.message, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                        it.detail?.let { detail ->
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.error)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (online) {
                    Button(
                        onClick = onSync,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Sync now")
                    }
                }
                OutlinedButton(
                    onClick = onSignOutAnyway,
                    enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Sign out anyway") }
                TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Cancel")
                }
            }
        },
    )
}
