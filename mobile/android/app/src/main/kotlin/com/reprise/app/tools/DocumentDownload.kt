package com.reprise.app.tools

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

internal const val FILES_OFFLINE = "Exporting and importing need a connection"

internal fun Exception.toolReason() =
    message
        .orEmpty()
        .trim()
        .trimEnd('.')
        .ifEmpty { "the reason was not reported" }

internal class DocumentDownloadViewModel : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun download(
        resolver: ContentResolver,
        uri: Uri,
        archive: Boolean,
        write: suspend (OutputStream) -> Unit,
    ) {
        viewModelScope.launch {
            busy = true
            error = null
            try {
                withContext(Dispatchers.IO) {
                    val stream = resolver.openOutputStream(uri) ?: throw IOException("the document could not be opened")
                    stream.use { write(it) }
                }
            } catch (cause: Exception) {
                val removed =
                    withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
                    }
                if (cause is CancellationException) throw cause
                val suffix =
                    when {
                        !removed -> " The storage provider could not remove the incomplete document."
                        archive -> " Nothing was saved."
                        else -> ""
                    }
                error = "The download did not complete: ${cause.toolReason()}.$suffix"
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun documentDownload(
    model: DocumentDownloadViewModel,
    mime: String,
    filename: String,
    archive: Boolean = false,
    write: suspend (OutputStream) -> Unit,
): () -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri ->
            if (uri != null) model.download(resolver, uri, archive, write)
        }
    return { picker.launch(filename) }
}
