package com.reprise.core.symptom

import com.reprise.core.MirrorRow
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

class SymptomDiaryContractTest {
    @Test
    fun should_matchTheWebDiary_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "symptom-diary.json",
            mapOf(
                "selectEntries" to { c ->
                    ids(diaryEntries(mirrored(c.getValue("rows")), c.textOrNull("region"), c.textOrNull("issueId")))
                },
                "selectIssues" to { c -> ids(diaryIssues(mirrored(c.getValue("rows")))) },
                "entriesInRange" to { c ->
                    ids(entriesInRange(flat(c.getValue("entries")), c.textOrNull("from"), c.textOrNull("to")))
                },
                "groupsOf" to { c ->
                    JsonArray(
                        dayGroups(flat(c.getValue("entries"))).map { (date, group) ->
                            JsonObject(mapOf("date" to JsonPrimitive(date), "ids" to ids(group)))
                        },
                    )
                },
                "severityPoints" to { c ->
                    JsonArray(
                        severityPoints(flat(c.getValue("entries"))).map {
                            JsonObject(mapOf("date" to JsonPrimitive(it.date), "value" to JsonPrimitive(it.value)))
                        },
                    )
                },
                "regionLabel" to { c -> JsonPrimitive(regionLabel(c.text("value"))) },
                "summariseSymptom" to { c -> JsonPrimitive(summariseSymptom(c["payload"])) },
                "summariseIssue" to { c -> JsonPrimitive(summariseIssue(c["payload"])) },
            ),
        )
    }

    private fun ids(rows: List<MirrorRow>): JsonElement = JsonArray(rows.map { JsonPrimitive(it.id) })

    /** Mirror rows as the case file writes them: an omitted `deletedAt` is a live row. */
    private fun mirrored(rows: JsonElement): List<MirrorRow> =
        rows.jsonArray.map {
            val row = it.jsonObject
            MirrorRow(
                row.text("id"),
                row.getValue("data").jsonObject,
                row.getValue("version").let { v -> (v as JsonPrimitive).content.toInt() },
                row.text("updatedAt"),
                row.textOrNull("deletedAt"),
            )
        }

    /** Flat entries: the whole object is the document, `deletedAt` is the row's. */
    private fun flat(entries: JsonElement): List<MirrorRow> =
        entries.jsonArray.map {
            val entry = it.jsonObject
            MirrorRow(entry.text("id"), entry, deletedAt = entry.textOrNull("deletedAt"))
        }
}
