package com.reprise.app.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reprise.app.auth.PasswordField
import com.reprise.core.formatIsoDay
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneOffset

@Composable
internal fun YourDataScreen(
    deletion: AccountDeletionViewModel,
    api: ExportApi,
    online: Flow<Boolean>,
    onBack: () -> Unit,
    belowTopBar: @Composable () -> Unit,
) {
    val connected by online.collectAsStateWithLifecycle(initialValue = false)
    val downloads = viewModel { DocumentDownloadViewModel() }
    DataToolScreen("Your data and account", onBack, belowTopBar) {
        if (!connected) ToolCaption(FILES_OFFLINE)
        ArchiveSection(downloads, api, enabled = connected)
        HorizontalDivider()
        DeleteAccountSection(deletion, connected)
    }
}

@Composable
internal fun ArchiveSection(
    downloads: DocumentDownloadViewModel,
    api: ExportApi,
    enabled: Boolean,
) {
    val download =
        documentDownload(downloads, "application/zip", "reprise-archive.zip", archive = true, api::downloadArchive)
    ToolHeading("Your data")
    ToolCaption("Everything Reprise holds for you in one archive: sessions, routines, measurements and symptoms.")
    Button(onClick = download, modifier = ToolTarget.fillMaxWidth(), enabled = enabled && !downloads.busy) {
        Icon(Icons.Rounded.FolderZip, null, Modifier.size(18.dp))
        Text(if (downloads.busy) "Downloading…" else "Download all my data", Modifier.padding(start = 8.dp))
    }
    downloads.error?.let { ToolNotice(it) }
}

@Composable
private fun DeleteAccountSection(
    model: AccountDeletionViewModel,
    enabled: Boolean,
) {
    val scheduled by model.scheduledFor.collectAsStateWithLifecycle()
    ToolHeading("Delete account")
    if (scheduled != null) {
        ToolCaption("Your account is scheduled for deletion. Use Cancel deletion at the top of the screen to keep it.")
    } else {
        DeletionForm(model, enabled)
    }
}

@Composable
private fun DeletionForm(
    model: AccountDeletionViewModel,
    enabled: Boolean,
) {
    var password by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(model) { model.clearRequestError() }
    val canSubmit = enabled && !model.busy && password.isNotEmpty()
    val submit = {
        if (canSubmit) {
            model.request(password)
            password = ""
        }
    }
    ToolCaption(
        "All your sessions, routines, measurements and symptoms will be permanently deleted 30 days " +
            "after you confirm. You can cancel until then.",
    )
    if (!enabled) ToolCaption("Requesting deletion needs a connection")
    PasswordField(
        value = password,
        onValueChange = { password = it },
        error = null,
        focusRequester = focus,
        contentType = ContentType.Password,
        onDone = submit,
        modifier = Modifier.fillMaxWidth(),
        support = "Your current password, to confirm it is you.",
        enabled = enabled && !model.busy,
    )
    Button(
        onClick = submit,
        modifier = ToolTarget.fillMaxWidth(),
        enabled = canSubmit,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
    ) { Text(if (model.busy) "Deleting…" else "Delete my account") }
    model.requestError?.let { ToolNotice(it) }
}

@Composable
internal fun PendingDeletionBanner(model: AccountDeletionViewModel) {
    val scheduled by model.scheduledFor.collectAsStateWithLifecycle()
    val value = scheduled ?: return
    val day =
        runCatching {
            Instant
                .parse(value)
                .atOffset(ZoneOffset.UTC)
                .toLocalDate()
                .toString()
        }.getOrDefault(value.substringBefore('T'))
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(
                    "Your account will be deleted on ${formatIsoDay(day)}.",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(onClick = model::cancel, enabled = !model.busy, modifier = ToolTarget) {
                    Text(if (model.busy) "Cancelling…" else "Cancel deletion")
                }
            }
            model.cancelError?.let { ToolNotice(it) }
        }
    }
}
