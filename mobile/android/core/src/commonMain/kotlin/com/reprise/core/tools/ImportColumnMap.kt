package com.reprise.core.tools

import com.reprise.core.api.model.ImportColumnPreview

const val UNCHOSEN_COLUMN = ""
const val IGNORE_COLUMN = "ignore"

/** Only the SUMMARY profile's columns are accepted by CsvColumnMap, in picker order. */
val COLUMN_TARGETS: Map<String, String> =
    linkedMapOf(
        "performed_on" to "Date",
        "exercise_name" to "Exercise name",
        "set_index" to "Set index",
        "weight_kg" to "Weight (kg)",
        "reps" to "Reps",
        "set_duration_seconds" to "Set duration (s)",
        "distance_km" to "Distance (km)",
        "per_side" to "Per side",
        "set_type" to "Set type",
        "rir" to "RIR",
        "rpe" to "RPE",
        "place" to "Place",
        "is_completed" to "Completed",
        "session_note" to "Session note",
    )

private val measures = setOf("weight_kg", "reps", "set_duration_seconds", "distance_km")

/**
 * The server's suggestion for each header, when the picker can show it. The detector also knows
 * columns outside SUMMARY (`rest_seconds`, `rpm`) that CsvColumnMap refuses, so those start unchosen.
 */
fun initialChoices(columns: List<ImportColumnPreview>): List<String> =
    columns.map {
        it.mappedColumn?.takeIf(COLUMN_TARGETS::containsKey) ?: UNCHOSEN_COLUMN
    }

fun missingRequirements(choices: List<String>): List<String> =
    buildList {
        if ("performed_on" !in choices) add("a date")
        if ("exercise_name" !in choices) add("an exercise name")
        if (choices.none { it in measures }) add("one measure")
    }

fun duplicateIndexes(choices: List<String>): List<Int> {
    val counts = choices.filterNot { it == UNCHOSEN_COLUMN || it == IGNORE_COLUMN }.groupingBy { it }.eachCount()
    return choices.indices.filter { counts.getOrElse(choices[it]) { 0 } > 1 }
}

/** Explicit Ignore is sent; an unchosen header is left out and the server ignores it. */
fun toColumnMap(
    columns: List<ImportColumnPreview>,
    choices: List<String>,
): Map<String, String> =
    buildMap {
        columns.zip(choices).forEach { (column, choice) ->
            if (choice != UNCHOSEN_COLUMN) put(column.header, choice)
        }
    }
