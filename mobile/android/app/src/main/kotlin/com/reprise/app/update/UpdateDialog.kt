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
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.Locale

const val CHECKSUM_FAILED = "The download did not match its checksum, so it was deleted. Nothing was installed."
const val DOWNLOAD_FAILED = "Could not download the update. Check your connection and try again."
const val INSTALL_FAILED = "Android could not install the update. Nothing was installed; try again later."

/**
 * Offers a newer release (frame 08). It checks each time the app comes to the front, not once per
 * start: since Android 12, Back leaves the process running, so a start can be days away. The
 * checker's daily limit decides whether that reaches GitHub.
 */
class UpdateViewModel(
    private val check: suspend (byHand: Boolean) -> UpdateStatus,
    private val download: suspend (Release, File) -> File,
    private val installer: Installer,
    private val directory: File,
) : ViewModel() {
    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Unknown)
        private set

    /** The release the dialog offers; null once dismissed, and not offered again in this run. */
    var offering by mutableStateOf<Release?>(null)
        private set
    var downloading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val oneAtATime = Mutex()
    private var dismissed: Release? = null
    private var checkingByHand by mutableStateOf(false)
    private var checkByHandFailed by mutableStateOf(false)

    /** After "Version 0.1.0" in Settings. */
    val versionSuffix: String
        get() {
            val current = status
            return when {
                checkingByHand -> "· checking…"
                current is UpdateStatus.Available -> "· ${current.release.version} available"
                checkByHandFailed -> "· could not check, tap to try again"
                current == UpdateStatus.UpToDate -> "· up to date · check again"
                else -> "· check for updates"
            }
        }

    /** The app came to the front. */
    fun refresh() {
        viewModelScope.launch { ask(byHand = false) }
    }

    /** Settings' version line: reopens a known offer, otherwise checks now. */
    fun versionTapped() {
        val known = status
        if (known is UpdateStatus.Available) {
            offering = known.release
            return
        }
        if (checkingByHand) return
        checkingByHand = true
        viewModelScope.launch {
            try {
                ask(byHand = true)
            } finally {
                checkingByHand = false
            }
        }
    }

    private suspend fun ask(byHand: Boolean) =
        oneAtATime.withLock {
            val answer = check(byHand)
            if (answer == UpdateStatus.Unknown) {
                // No answer does not undo an earlier one.
                if (byHand) checkByHandFailed = true
                return@withLock
            }
            checkByHandFailed = false
            status = answer
            val release = (answer as? UpdateStatus.Available)?.release
            if (!downloading && release != null && (byHand || release != dismissed)) offering = release
        }

    fun later() {
        dismissed = offering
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
    LifecycleStartEffect(viewModel) {
        viewModel.refresh()
        onStopOrDispose {}
    }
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
