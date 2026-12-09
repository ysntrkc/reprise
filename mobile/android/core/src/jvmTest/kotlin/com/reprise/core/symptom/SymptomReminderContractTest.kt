package com.reprise.core.symptom

import com.reprise.core.MirrorRow
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

class SymptomReminderContractTest {
    @Test
    fun should_matchTheWebReminder_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "symptom-reminder.json",
            mapOf(
                "reminderFor" to { c ->
                    val exercise = c.getValue("exercise").jsonObject
                    val found =
                        reminderFor(
                            ExerciseLinkable(exercise.textOrNull("exerciseId"), exercise.textOrNull("customName")),
                            flat(c.getValue("entries")),
                            flat(c.getValue("issues")),
                            c.text("sessionId"),
                            c.text("performedOn"),
                        )
                    if (found == null) {
                        JsonNull
                    } else {
                        JsonObject(
                            mapOf(
                                "entryId" to JsonPrimitive(found.entry.id),
                                "issueTitle" to (found.issueTitle?.let(::JsonPrimitive) ?: JsonNull),
                                "otherCount" to JsonPrimitive(found.otherCount),
                                "daysAgo" to JsonPrimitive(found.daysAgo),
                            ),
                        )
                    }
                },
                "formatReminderNote" to { c ->
                    val reminder = c.getValue("reminder").jsonObject
                    val entry = reminder.getValue("entry").jsonObject
                    JsonPrimitive(
                        formatReminderNote(
                            Reminder(
                                MirrorRow(entry.text("id"), entry),
                                reminder.textOrNull("issueTitle"),
                                reminder.getValue("otherCount").jsonPrimitive.int,
                                reminder
                                    .getValue("daysAgo")
                                    .jsonPrimitive.int
                                    .toLong(),
                            ),
                        ),
                    )
                },
            ),
        )
    }

    /** Flat rows: the whole object is the document, `deletedAt` is the row's. */
    private fun flat(rows: JsonElement): List<MirrorRow> =
        (rows as JsonArray).map {
            val row = it.jsonObject
            MirrorRow(
                row.text("id"),
                row,
                updatedAt = row.textOrNull("updatedAt"),
                deletedAt = row.textOrNull("deletedAt"),
            )
        }
}
