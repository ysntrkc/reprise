package com.reprise.core.symptom

import com.reprise.core.MirrorRow
import com.reprise.core.text
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/*
 * The diary's ordering and grouping, ported from the web's `features/symptom/diary.ts`. Rows are the
 * mirrored documents; dates and timestamps are ISO text, which orders the same by code point as the
 * web's `localeCompare` does for these shapes.
 */

data class SeverityPoint(
    val date: String,
    val value: Double,
)

private fun MirrorRow.occurredOn() = data.text("occurredOn").orEmpty()

/** Live entries matching the filters, newest day first, then newest edit. */
fun diaryEntries(
    rows: List<MirrorRow>,
    region: String?,
    issueId: String?,
): List<MirrorRow> =
    rows
        .filter {
            it.deletedAt == null &&
                (region == null || it.data.text("bodyRegion") == region) &&
                (issueId == null || it.data.text("issueId") == issueId)
        }.sortedWith(compareByDescending<MirrorRow> { it.occurredOn() }.thenByDescending { it.updatedAt.orEmpty() })

/** Live issues, open before resolved, newest opened first. */
fun diaryIssues(rows: List<MirrorRow>): List<MirrorRow> =
    rows
        .filter { it.deletedAt == null }
        .sortedWith(
            compareBy<MirrorRow> { if (it.data["resolvedOn"].let { r -> r == null || r is JsonNull }) 0 else 1 }
                .thenByDescending { it.data.text("openedOn").orEmpty() },
        )

/** Entries whose day falls within [from]..[to], both inclusive; a null bound is open. */
fun entriesInRange(
    entries: List<MirrorRow>,
    from: String?,
    to: String?,
): List<MirrorRow> =
    entries.filter { (from == null || it.occurredOn() >= from) && (to == null || it.occurredOn() <= to) }

/** One heading per day, in the order each day first appears. */
fun dayGroups(entries: List<MirrorRow>): List<Pair<String, List<MirrorRow>>> =
    entries.groupBy { it.occurredOn() }.toList()

/** The highest severity of each day, oldest day first; a deleted entry counts for nothing. */
fun severityPoints(entries: List<MirrorRow>): List<SeverityPoint> =
    entries
        .filter { it.deletedAt == null }
        .groupBy { it.occurredOn() }
        .toSortedMap()
        .map { (date, day) ->
            SeverityPoint(date, day.maxOf { (it.data["severity"] as? JsonPrimitive)?.doubleOrNull ?: Double.NaN })
        }
