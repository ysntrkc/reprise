package com.reprise.core.recovery

import com.reprise.core.MirrorRow
import com.reprise.core.parseIsoDate
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

class StrengthAfterBreakTest {
    @Test
    fun should_matchStrengthAfterBreak_when_theSharedCasesRun() {
        // Given / When / Then
        runCases("strength-retention.json", mapOf("strengthAfterBreak" to ::retention))
    }

    private fun retention(case: JsonObject): JsonObject {
        val sessions =
            case.getValue("sessions").jsonArray.map {
                val row = it.jsonObject
                MirrorRow(row.text("id"), row.getValue("data").jsonObject, deletedAt = row.textOrNull("deletedAt"))
            }
        val today = requireNotNull(parseIsoDate(case.text("today")))
        return when (val result = strengthAfterBreak(sessions, case.text("exerciseId"), today)) {
            StrengthAfterBreak.None -> {
                buildJsonObject { put("kind", "NONE") }
            }

            is StrengthAfterBreak.LongBreak -> {
                buildJsonObject {
                    put("kind", "LONG_BREAK")
                    put("daysOff", result.daysOff)
                    put("lastTrained", result.lastTrained)
                }
            }

            is StrengthAfterBreak.Range -> {
                buildJsonObject {
                    put("kind", "RANGE")
                    put("daysOff", result.daysOff)
                    put("lastTrained", result.lastTrained)
                    put("recentBestKg", result.recentBestKg)
                    put("recentBestOn", result.recentBestOn)
                    put("lowPercent", result.lowPercent)
                    put("highPercent", result.highPercent)
                    put("lowKg", result.lowKg)
                    put("highKg", result.highKg)
                }
            }
        }
    }
}
