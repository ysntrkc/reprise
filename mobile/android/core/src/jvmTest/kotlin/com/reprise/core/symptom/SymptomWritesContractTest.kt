package com.reprise.core.symptom

import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.texts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test

class SymptomWritesContractTest {
    @Test
    fun should_matchTheWebSymptomWrites_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "symptom-writes.json",
            mapOf(
                "symptomEntryInput" to { c ->
                    outcome(validateSymptomEntry(c.getValue("input").decoded<SymptomEntryPayload>(), c.text("today")))
                },
                "symptomIssueInput" to { c ->
                    outcome(validateSymptomIssue(c.getValue("input").decoded<SymptomIssuePayload>()))
                },
                "customNameSnapshot" to { c -> JsonPrimitive(customNameSnapshot(c.textOrNull("input"))) },
                "sessionPrefill" to ::prefill,
                "removeSymptomLink" to { c -> JsonPrimitive(clearedField(SymptomLink.fromKey(c.text("link")))) },
                "symptomQueuedAt" to { c ->
                    val parents =
                        c.getValue("parents").jsonArray.map {
                            it.jsonPrimitive.content.takeIf { _ ->
                                it !is JsonNull
                            }
                        }
                    JsonPrimitive(symptomQueuedAt(c.text("retained"), parents))
                },
            ),
        )
    }

    private fun outcome(errors: Map<String, String>): JsonElement =
        if (errors.isEmpty()) {
            buildJsonObject { put("valid", true) }
        } else {
            JsonObject(mapOf("errors" to encoded(errors)))
        }

    private fun prefill(case: JsonObject): JsonElement {
        val exercise =
            (case["exercise"] as? JsonObject)?.let {
                ExerciseLinkable(it.textOrNull("exerciseId"), it.textOrNull("customName"))
            }
        val result = sessionPrefill(case.text("sessionId"), case.text("performedOn"), exercise)
        return buildJsonObject {
            put("occurredOn", result.occurredOn)
            put("relatedSessionId", result.relatedSessionId)
            result.exercise?.let {
                put("relatedExerciseId", it.relatedExerciseId)
                put("customExerciseName", it.customExerciseName)
            }
        }
    }

    /** Which of the three links an entry carrying all of them lost. */
    private fun clearedField(link: SymptomLink): String {
        val entry = SymptomEntryPayload(relatedSessionId = "s", relatedExerciseId = "e", issueId = "i")
        val after = entry.withoutLink(link)
        return listOfNotNull(
            "relatedSessionId".takeIf { after.relatedSessionId == null },
            "relatedExerciseId".takeIf { after.relatedExerciseId == null },
            "issueId".takeIf { after.issueId == null },
        ).single()
    }
}
