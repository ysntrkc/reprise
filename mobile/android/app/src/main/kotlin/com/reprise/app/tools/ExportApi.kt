package com.reprise.app.tools

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.UploadPart
import com.reprise.app.data.api.decodeBody
import com.reprise.app.data.api.queryPath
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.model.ImportConfirmRequest
import com.reprise.core.api.model.ImportPreviewResponse
import com.reprise.core.api.model.ImportResultResponse
import com.reprise.core.tools.ExportOptions
import com.reprise.core.tools.buildExportPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import java.io.InputStream
import java.io.OutputStream
import java.time.ZoneId

class ExportApi(
    private val api: ApiClient,
    private val online: Flow<Boolean>,
) {
    suspend fun export(
        options: ExportOptions,
        sink: OutputStream,
    ) = download(buildExportPath(options), sink)

    suspend fun downloadTemplate(
        format: String,
        sink: OutputStream,
    ) = download(queryPath("/export/sessions/template", "format" to format.lowercase()), sink)

    suspend fun downloadArchive(sink: OutputStream) = download("/export/archive", sink)

    suspend fun previewImport(
        filename: String,
        mediaType: String,
        columnMap: Map<String, String>? = null,
        openStream: () -> InputStream,
    ): ImportPreviewResponse {
        requireOnline()
        val parts =
            buildList {
                add(UploadPart.File("file", filename, mediaType, openStream))
                add(UploadPart.Text("timeZone", ZoneId.systemDefault().id))
                if (columnMap != null) {
                    val json = Json.encodeToString(columnMap)
                    add(UploadPart.File("columnMap", "column-map.json", "application/json") { json.byteInputStream() })
                }
            }
        return api.upload("/import/sessions", parts).decodeBody()
    }

    suspend fun confirmImport(draft: ImportConfirmRequest): ImportResultResponse {
        requireOnline()
        return api.request("POST", "/import/sessions/confirm", Json.encodeToJsonElement(draft)).decodeBody()
    }

    private suspend fun download(
        path: String,
        sink: OutputStream,
    ) {
        requireOnline()
        api.download(path, sink)
    }

    private suspend fun requireOnline() {
        if (!online.first()) throw OfflineException("Exporting and importing need a connection")
    }
}
