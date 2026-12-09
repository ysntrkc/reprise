package com.reprise.app.conflict

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.data.db.DeadLetterDao
import com.reprise.app.data.db.DeadLetterEntity
import kotlinx.coroutines.launch

private val NOUNS =
    mapOf(
        "ROUTINE" to "Routine",
        "WORKOUT_SESSION" to "Workout session",
        "PLACE" to "Place",
        "SYMPTOM_ENTRY" to "Symptom",
        "SYMPTOM_ISSUE" to "Symptom issue",
        "UNKNOWN" to "A change the app did not recognise",
    )

private fun count(n: Int) = "$n change${if (n == 1) "" else "s"}"

/**
 * The changes the server refused for good. Port of `web/src/components/DeadLetterNotice.tsx`, whose
 * comments carry the reasoning: without it a refused write empties the outbox and the app looks synced
 * while the work exists on this device alone. Outbound is the user's own work; inbound (`UNKNOWN`) is a
 * server change this device could not read, so the two get opposite reassurances.
 */
@Composable
fun DeadLetterNotice(dao: DeadLetterDao) {
    // Null until the read resolves: "nothing was lost" is not known yet.
    val letters by remember(dao) { dao.observe() }.collectAsStateWithLifecycle(initialValue = null)
    val all = letters ?: return
    if (all.isEmpty()) return
    val scope = rememberCoroutineScope()
    var dismissError by remember { mutableStateOf<String?>(null) }
    val dismiss: (Long) -> Unit = { id ->
        dismissError = null
        scope.launch {
            // A silent failure looks like success, and this row is the last record of the change.
            runCatching { dao.delete(id) }.onFailure { dismissError = "Could not dismiss this. Try again." }
        }
    }
    val (inbound, outbound) = all.partition { it.entityType == "UNKNOWN" }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        Column(Modifier.padding(12.dp)) {
            dismissError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium) }
            if (outbound.isNotEmpty()) {
                Text("${count(outbound.size)} could not be saved to the server.", fontWeight = FontWeight.Medium)
                Text("They are only on this device, and they will not be sent again.")
                Text(
                    "Copy anything you need from these first: Reprise cannot re-create them for you, and " +
                        "discarding one removes the last record of it.",
                )
                Entries(outbound, "Discard permanently — this change will not be saved or retried", dismiss)
            }
            if (inbound.isNotEmpty()) {
                if (outbound.isNotEmpty()) Spacer(Modifier.height(12.dp))
                Text("${count(inbound.size)} could not be read on this device.", fontWeight = FontWeight.Medium)
                Text(
                    "They are still on the server — this is a record that they did not appear here, not the " +
                        "only copy of them. Nothing needs copying down.",
                )
                Entries(inbound, "Dismiss — the server still has this change", dismiss)
            }
        }
    }
}

@Composable
private fun Entries(
    group: List<DeadLetterEntity>,
    label: String,
    dismiss: (Long) -> Unit,
) = group.forEach { entry ->
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(NOUNS[entry.entityType] ?: entry.entityType, fontWeight = FontWeight.Medium)
    Text(entry.detail)
    OutlinedButton(onClick = { dismiss(entry.id) }) { Text(label) }
}
