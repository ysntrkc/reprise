package com.reprise.core.tools

/*
 * Export's request path, formats and file name, ported from the web's `features/export/download.ts`.
 * Resource and format use the web's spelling: `sessions`, `measurements`, `symptoms`; `CSV`, `JSON`, `PDF`.
 */

data class ExportOptions(
    val resource: String,
    val format: String,
    val profile: String,
    val from: String,
    val to: String,
)

private val ALL_FORMATS = listOf("CSV", "JSON", "PDF")

/** Measurements have no PDF report; the server answers 400 to one, so it is never offered. */
fun availableExportFormats(resource: String): List<String> =
    if (resource == "measurements") listOf("CSV", "JSON") else ALL_FORMATS

// shortcut: values are enum words and ISO dates, so none needs percent-encoding; encode them if free text ever joins.
fun buildExportPath(options: ExportOptions): String {
    val params = mutableListOf("format=${options.format}")
    if (options.resource == "sessions" && options.format != "PDF") params += "profile=${options.profile}"
    if (options.from != "") params += "from=${options.from}"
    if (options.to != "") params += "to=${options.to}"
    return "/export/${options.resource}?${params.joinToString("&")}"
}

fun fallbackFilename(
    resource: String,
    format: String,
): String = "reprise-$resource.${format.lowercase()}"
