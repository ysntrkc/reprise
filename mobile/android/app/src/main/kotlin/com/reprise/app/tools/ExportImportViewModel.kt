package com.reprise.app.tools

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.core.api.model.ImportColumnPreview
import com.reprise.core.api.model.ImportConfirmRequest
import com.reprise.core.api.model.ImportPreviewResponse
import com.reprise.core.api.model.ImportResultResponse
import com.reprise.core.api.model.NameDecision
import com.reprise.core.tools.ExportOptions
import com.reprise.core.tools.duplicateIndexes
import com.reprise.core.tools.missingRequirements
import com.reprise.core.tools.toColumnMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal class ExportImportViewModel(
    private val api: ExportApi,
    private val requestPull: () -> Unit,
) : ViewModel() {
    var filename by mutableStateOf<String?>(null)
        private set
    var preview by mutableStateOf<ImportPreviewResponse?>(null)
        private set
    var columnsToMap by mutableStateOf<List<ImportColumnPreview>>(emptyList())
        private set
    var decisions by mutableStateOf<Map<String, NameDecision>>(emptyMap())
        private set
    var result by mutableStateOf<ImportResultResponse?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    // Keep the picked document, not its bytes. Each preview (or auth replay) opens it afresh.
    private var document: ImportDocument? = null

    suspend fun download(
        options: ExportOptions,
        sink: OutputStream,
    ) = api.export(options, sink)

    suspend fun template(
        format: String,
        sink: OutputStream,
    ) = api.downloadTemplate(format, sink)

    fun chooseFile(
        resolver: ContentResolver,
        uri: Uri,
    ) {
        runImport("The file could not be previewed") {
            clearFile()
            val (name, mime) =
                withContext(Dispatchers.IO) {
                    resolver.documentName(uri) to (resolver.getType(uri) ?: "application/octet-stream")
                }
            val picked =
                ImportDocument(name, mime) {
                    resolver.openInputStream(uri) ?: throw IOException("the document could not be opened")
                }
            val next = api.previewImport(picked.name, picked.mime, openStream = picked.openStream)
            filename = name
            document = picked
            showPreview(next)
        }
    }

    fun previewWithMap(choices: List<String>) {
        val picked = document ?: return
        if (columnsToMap.isEmpty() || choices.size != columnsToMap.size) return
        if (missingRequirements(choices).isNotEmpty() || duplicateIndexes(choices).isNotEmpty()) return
        val map = toColumnMap(columnsToMap, choices)
        runImport("The file could not be previewed") {
            showPreview(api.previewImport(picked.name, picked.mime, map, picked.openStream))
        }
    }

    fun editColumnMap() {
        val columns = preview?.columns.orEmpty()
        if (busy || result != null || columns.isEmpty()) return
        decisions = emptyMap()
        error = null
        showColumnMap(columns)
    }

    fun abandonColumnMap() {
        if (busy) return
        clearFile()
        error = null
    }

    private fun showPreview(next: ImportPreviewResponse) {
        val columns = next.columns.orEmpty()
        if (next.needsColumnMap == true && columns.isNotEmpty()) {
            showColumnMap(columns)
        } else {
            columnsToMap = emptyList()
            preview = next
        }
    }

    private fun showColumnMap(columns: List<ImportColumnPreview>) {
        columnsToMap = columns
        preview = null
    }

    private fun clearFile() {
        document = null
        filename = null
        columnsToMap = emptyList()
        preview = null
        decisions = emptyMap()
        result = null
    }

    fun chooseDecision(decision: NameDecision) {
        if (!busy && result == null) decisions = decisions + (decision.name to decision)
    }

    val ready: Boolean
        get() =
            !busy && result == null && !preview?.rows.isNullOrEmpty() &&
                preview?.unresolvedNames.orEmpty().all { it.name in decisions }

    fun confirm() {
        if (!ready) return
        val draft =
            ImportConfirmRequest(
                rows = preview?.rows.orEmpty(),
                decisions = preview?.unresolvedNames.orEmpty().map { decisions.getValue(checkNotNull(it.name)) },
            )
        runImport("The import did not complete") {
            result = api.confirmImport(draft)
            requestPull()
        }
    }

    private fun runImport(
        failure: String,
        action: suspend () -> Unit,
    ) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            error = null
            try {
                action()
            } catch (cause: CancellationException) {
                throw cause
            } catch (cause: Exception) {
                error = "$failure: ${cause.toolReason()}"
            } finally {
                busy = false
            }
        }
    }
}

private data class ImportDocument(
    val name: String,
    val mime: String,
    val openStream: () -> InputStream,
)

private fun ContentResolver.documentName(uri: Uri): String =
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: throw IOException("the document name could not be read")
