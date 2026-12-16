package com.reprise.core.recovery

import com.reprise.core.MirrorRow
import com.reprise.core.d
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test

class RecoveryTest {
    @Test
    fun should_matchRecovery_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "recovery.json",
            mapOf(
                "computeRecovery" to ::recovery,
                "recoveryState" to { JsonPrimitive(recoveryState(it.d("fatigue")).name) },
            ),
            absoluteTolerance = 1e-12,
        )
    }

    private fun recovery(case: JsonObject): JsonObject {
        val now = case.text("now")
        val zone = ZoneId.systemDefault()
        val result =
            computeRecovery(
                sessions = case.mirrorRows("sessions"),
                exercisesById = case.mirrorRows("exercises").associateBy { it.id },
                now = if (now.endsWith("Z")) Instant.parse(now) else LocalDateTime.parse(now).atZone(zone).toInstant(),
                zone = zone,
            )
        val expected = case.getValue("expected").jsonObject
        val muscles = result.muscles.associateBy { it.muscle }
        return buildJsonObject {
            put(
                "fatigue",
                buildJsonObject {
                    for (muscle in expected.getValue("fatigue").jsonObject.keys) {
                        put(muscle, muscles.getValue(muscle).fatigue)
                    }
                },
            )
            expected["muscles"]?.jsonObject?.let { rows ->
                put(
                    "muscles",
                    buildJsonObject {
                        for ((muscle, fields) in rows) {
                            val row = muscles.getValue(muscle)
                            val metrics =
                                buildJsonObject {
                                    put("hardSets7d", row.hardSets7d)
                                    put("volumeKg7d", row.volumeKg7d)
                                    put("state", row.state.name)
                                    put("hoursSinceLastTrained", row.hoursSinceLastTrained)
                                    put("notTrainedLately", row.notTrainedLately)
                                }
                            put(muscle, JsonObject(metrics.filterKeys(fields.jsonObject::containsKey)))
                        }
                    },
                )
            }
            if ("suggestions" in expected) put("suggestions", encoded(result.suggestions))
            if ("hasRecentSession" in expected) put("hasRecentSession", result.hasRecentSession)
        }
    }

    private fun JsonObject.mirrorRows(key: String): List<MirrorRow> =
        getValue(key).jsonArray.map {
            val row = it.jsonObject
            MirrorRow(row.text("id"), row.getValue("data").jsonObject, deletedAt = row.textOrNull("deletedAt"))
        }
}
