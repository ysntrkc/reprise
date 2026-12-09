package com.reprise.app.share

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.ui.Overline
import com.reprise.app.ui.SheetHeader
import com.reprise.core.api.model.OutgoingShareResponse.Status
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val SEND_TO_PERSON = "Send to a person"
private const val CREATE_A_LINK = "Create a link"
private const val SHARED_SO_FAR = "Shared so far"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareSheet(
    viewModel: ShareViewModel,
    routineName: String,
) {
    val online by viewModel.online.collectAsStateWithLifecycle(initialValue = false)
    val pending by viewModel.pending.collectAsStateWithLifecycle(initialValue = false)
    val history = online && viewModel.history
    val title = "Share $routineName"
    val scroll = key(history) { rememberScrollState() }
    ModalBottomSheet(
        onDismissRequest = viewModel::close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SheetHeader(
                if (history) SHARED_SO_FAR else title,
                viewModel::close,
                backLabel = if (history) "Back to $title" else null,
                onBack = viewModel::exitHistory,
            )
            when {
                !online -> {
                    ShareMessage(SHARE_NEEDS_CONNECTION, error = true)
                }

                history -> {
                    viewModel.error?.let { ShareMessage(it, error = true) }
                    SharedSoFar(viewModel)
                }

                else -> {
                    viewModel.error?.let { ShareMessage(it, error = true) }
                    ShareForm(viewModel, pending)
                }
            }
        }
    }
}

@Composable
private fun ShareForm(
    viewModel: ShareViewModel,
    pending: Boolean,
) {
    val linkMode = viewModel.mode == ShareMode.LINK
    ShareSegments(
        "Delivery mode",
        listOf(ShareMode.EMAIL to SEND_TO_PERSON, ShareMode.LINK to CREATE_A_LINK),
        viewModel.mode,
        !viewModel.busy,
        viewModel::changeMode,
    )
    ShareCaption(
        "They get exercises, order, sets, reps, times, rest and notes. Never weights or history." +
            if (linkMode) " Only people with a Reprise account can add it." else "",
    )
    val url = viewModel.url
    if (linkMode) {
        Audience(viewModel)
        if (url == null) {
            Overline("Expires in")
            ShareSegments(
                "Link expiry",
                listOf(1 to "1 day", 7 to "7 days", 30 to "30 days"),
                viewModel.days,
                !viewModel.busy,
                viewModel::changeDays,
            )
        } else {
            val days = viewModel.days
            LinkCreated(url, "${audience(viewModel.reusable)} · expires in $days ${if (days == 1) "day" else "days"}")
        }
    } else {
        OutlinedTextField(
            value = viewModel.email,
            onValueChange = viewModel::changeEmail,
            label = { Text("Email address") },
            supportingText = { Text("They’ll find it on Train. They have 30 days to add it.") },
            enabled = !viewModel.busy,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth(),
        )
        if (viewModel.sent) ShareMessage("Sent, if that address has a Reprise account")
    }
    if (pending) ShareMessage("The last synced version is shared")
    if (!linkMode) ShareCaption("Pending sends are not shown in Shared so far.")
    OutlinedButton(
        onClick = viewModel::showHistory,
        enabled = !viewModel.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) { Text(SHARED_SO_FAR) }
    if (!linkMode || url == null) {
        Button(
            onClick = if (linkMode) viewModel::create else viewModel::send,
            enabled = !viewModel.busy && (linkMode || viewModel.emailValid),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) { Text(if (linkMode) "Create link" else "Send") }
    }
}

@Composable
private fun Audience(viewModel: ShareViewModel) {
    Overline("Who can add it")
    ShareSegments(
        "Who can add it",
        listOf(false to audience(false), true to audience(true)),
        viewModel.reusable,
        !viewModel.busy && viewModel.url == null,
        viewModel::changeAudience,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> ShareSegments(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { contentDescription = label }) {
        options.forEachIndexed { index, (value, text) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp),
                label = { Text(text) },
            )
        }
    }
}

@Composable
private fun LinkCreated(
    url: String,
    summary: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Link created", style = MaterialTheme.typography.titleMedium)
            ShareCaption(summary)
            SelectionContainer { Text(url, style = MaterialTheme.typography.bodySmall) }
            ShareCaption("Shown only now. Copy or share it before closing.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = {
                        if (copyShareLink(context, url)) scope.launch { snack.showSnackbar("Copied") }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Copy") }
                FilledTonalButton(
                    onClick = {
                        try {
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
                            context.startActivity(Intent.createChooser(send, null))
                        } catch (_: ActivityNotFoundException) {
                            scope.launch { snack.showSnackbar("Sharing failed. Try again.") }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Share") }
            }
        }
    }
    SnackbarHost(snack)
}

private fun copyShareLink(
    context: Context,
    url: String,
): Boolean {
    val clip = ClipData.newPlainText("Reprise", url)
    clip.description.extras =
        PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    return Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2
}

@Composable
private fun SharedSoFar(viewModel: ShareViewModel) {
    Overline("Links")
    viewModel.links.forEach { link ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(audience(link.reusable == true), style = MaterialTheme.typography.titleSmall)
                val count = link.acceptedCount ?: 0
                val status = statusLabel(link.status)
                ShareCaption(
                    listOfNotNull(
                        status,
                        "$count ${if (count == 1) "acceptance" else "acceptances"}",
                    ).joinToString(" · "),
                )
                if (link.status == Status.EXPIRED) {
                    shareDate(link.expiresAt)?.let { ShareCaption("Expired $it") }
                } else {
                    link.recipient?.displayName?.let { ShareCaption(it) }
                    val dates =
                        listOfNotNull(
                            shareDate(link.expiresAt)?.let { "Expires $it" },
                            shareDate(link.createdAt)?.let { "created $it" },
                        )
                    if (dates.isNotEmpty()) ShareCaption(dates.joinToString(" · "))
                }
            }
            val id = link.id
            if (link.status == Status.PENDING && id != null) {
                OutlinedButton(
                    onClick = { viewModel.revoke(id) },
                    enabled = !viewModel.busy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Revoke") }
            }
        }
        HorizontalDivider()
    }
    Overline("Answered sends")
    viewModel.answered.forEach { email ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            statusLabel(email.status)?.let { ShareCaption(it) }
            email.recipient?.displayName?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        }
        shareDate(email.createdAt)?.let { ShareCaption("Created $it") }
        HorizontalDivider()
    }
    ShareCaption(
        "Revoking a link stops new copies. Copies already added stay. A send nobody has answered yet is not listed.",
    )
}

@Composable
internal fun ShareCaption(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun ShareMessage(
    text: String,
    error: Boolean = false,
) = Text(
    text,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.semantics { liveRegion = if (error) LiveRegionMode.Assertive else LiveRegionMode.Polite },
)

private fun audience(reusable: Boolean) = if (reusable) "Anyone with the link" else "One person"

private fun statusLabel(status: Status?) =
    when (status) {
        Status.PENDING -> "Active"
        Status.ACCEPTED -> "Accepted"
        Status.DECLINED -> "Declined"
        Status.REVOKED -> "Revoked"
        Status.EXPIRED -> "Expired"
        null -> null
    }

private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

private fun shareDate(value: String?): String? =
    value?.let { runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()).format(DATE) }.getOrNull() }
