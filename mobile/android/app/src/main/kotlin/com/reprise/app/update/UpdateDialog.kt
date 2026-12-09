package com.reprise.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.Locale

const val CHECKSUM_FAILED = "The download did not match its checksum, so it was deleted. Nothing was installed."
const val DOWNLOAD_FAILED = "Could not download the update. Check your connection and try again."
const val INSTALL_FAILED = "Android could not install the update. Nothing was installed; try again later."

/** Checks once on start and offers a newer release (frame 08). */
class UpdateViewModel(
    check: suspend () -> UpdateStatus,
    private val download: suspend (Release, File) -> File,
    private val installer: Installer,
    private val directory: File,
) : ViewModel() {
    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Unknown)
        private set

    /** The release the dialog offers; null once dismissed for this run. */
    var offering by mutableStateOf<Release?>(null)
        private set
    var downloading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** After "Version 0.1.0" on home; null while nothing is known. */
    val versionSuffix: String?
        get() =
            when (val current = status) {
                UpdateStatus.Unknown -> null
                UpdateStatus.UpToDate -> "· up to date"
                is UpdateStatus.Available -> "· ${current.release.version} available"
            }

    init {
        viewModelScope.launch {
            status = check()
            offering = (status as? UpdateStatus.Available)?.release
        }
    }

    /** Home's "available" line reopens the offer. */
    fun reopen() {
        offering = (status as? UpdateStatus.Available)?.release
    }

    fun later() {
        offering = null
    }

    fun install() {
        val release = offering ?: return
        if (downloading) return
        if (!installer.canInstall()) {
            installer.openInstallSettings()
            return
        }
        error = null
        downloading = true
        viewModelScope.launch {
            try {
                installer.install(download(release, directory))
                offering = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ChecksumMismatchException) {
                error = CHECKSUM_FAILED
            } catch (_: IOException) {
                error = DOWNLOAD_FAILED
            } catch (_: Exception) {
                // Android's installer refused the session: no crash, and nothing installed.
                error = INSTALL_FAILED
            } finally {
                downloading = false
            }
        }
    }
}

@Composable
fun UpdateDialog(viewModel: UpdateViewModel) {
    val release = viewModel.offering ?: return
    val colors = MaterialTheme.colorScheme
    val megabytes = String.format(Locale.UK, "%.1f MB", release.apkBytes / 1_000_000.0)
    AlertDialog(
        onDismissRequest = viewModel::later,
        icon = { Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = colors.primary) },
        title = { Text("Version ${release.version} is ready", textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (release.notes.isNotBlank()) Text(release.notes, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "$megabytes from GitHub. Android asks you to confirm the install. Your data stays on this phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (viewModel.downloading) LinearProgressIndicator(Modifier.fillMaxWidth())
                viewModel.error?.let {
                    Text(
                        it,
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
        },
        dismissButton = { TextButton(onClick = viewModel::later) { Text("Later") } },
        confirmButton = {
            TextButton(onClick = viewModel::install, enabled = !viewModel.downloading) {
                Text("Download and install", fontWeight = FontWeight.Bold)
            }
        },
    )
}
