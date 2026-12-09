package com.reprise.core.routine

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class UpdateFromSessionContractTest {
    @Test
    fun should_matchTheWebUpdate_when_recordedRuleAndSheetCasesRun() {
        // Given
        contractCases("routine-update-from-session.json", "planRoutineUpdate").forEach { c ->
            val args = c.getValue("args").jsonArray
            val ids =
                c
                    .getValue("ids")
                    .jsonArray
                    .map { it.jsonPrimitive.content }
                    .iterator()
            // When
            val plan = planRoutineUpdate(parseDraft(args[0].jsonObject), sessionCase(args[1].jsonObject)) { ids.next() }
            val actual =
                buildJsonObject {
                    put("draft", routineDocument(plan.draft))
                    put(
                        "changes",
                        buildJsonObject {
                            plan.changes.forEach { (id, change) ->
                                put(
                                    id,
                                    buildJsonObject {
                                        put("added", change.added)
                                        change.setsFrom?.let { put("setsFrom", it) }
                                        change.setsTo?.let { put("setsTo", it) }
                                    },
                                )
                            }
                        },
                    )
                    put("removed", JsonArray(plan.removed.map(::routineEntryDocument)))
                    put("unchanged", plan.unchanged)
                    put("empty", plan.empty)
                }
            // Then: exact keys, including absent bodyweight versus explicit false.
            assertJsonEquals(c.getValue("expected"), actual, c.text("name"))
            assertEquals(false, ids.hasNext())
        }
    }

    @Test
    fun should_matchTheWebWarning_when_recordedClocksAreCompared() {
        // Given
        contractCases("routine-update-from-session.json", "routineChangedSince").forEach { c ->
            val args = c.getValue("args").jsonArray
            val row = args[0].jsonObject
            // When
            val actual =
                routineChangedSince(
                    row.text("updatedAt"),
                    row.textOrNull("clientUpdatedAt"),
                    sessionCase(args[1].jsonObject),
                )
            // Then
            assertEquals(c.getValue("expected").jsonPrimitive.boolean, actual, c.text("name"))
        }
    }
}
