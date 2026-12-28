package com.reprise.core.stats

import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.formatCalendarDay
import com.reprise.core.formatIsoDay
import com.reprise.core.formatTime
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId
import kotlin.test.Test

class StatsFormatContractTest {
    @Test
    fun should_useTheSameStatsWording_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "stats-format.json",
            mapOf(
                "formatEstimate" to { c -> JsonPrimitive(formatEstimate(c.d("value"), c.weightUnit())) },
                "formatEstimateRange" to { c ->
                    JsonPrimitive(formatEstimateRange(c.d("low"), c.d("high"), c.weightUnit()))
                },
                "formatPercent" to { c -> JsonPrimitive(formatPercent(c.d("value"))) },
                "formatTrend" to { c ->
                    val trend = formatTrend(c.getValue("trend").decoded(), c.text("unit"), c.weightUnit(), c.estimate())
                    JsonPrimitive(trend)
                },
                "formatRecordValue" to { c ->
                    JsonPrimitive(formatRecordValue(c.getValue("record").decoded(), c.weightUnit()))
                },
                "formatProducingSet" to { c ->
                    JsonPrimitive(formatProducingSet(c.getValue("set").decoded(), c.weightUnit()))
                },
                "chartSummary" to { c ->
                    val values = c.getValue("points").decoded<List<JsonObject>>().map { it.d("value") }
                    JsonPrimitive(
                        chartSummary(
                            c.text("label"),
                            values,
                            c.text("unit"),
                            c.textOrNull("itemNoun") ?: "session",
                            c.weightUnit(),
                            c.estimate(),
                        ),
                    )
                },
                "unsyncedMessage" to { c -> JsonPrimitive(unsyncedMessage(c.text("count").toInt())) },
                "formatCalendarDay" to { c -> JsonPrimitive(formatCalendarDay(c.date("date"))) },
                "formatIsoDay" to { c -> JsonPrimitive(formatIsoDay(c.text("value"))) },
                "formatTime" to { c ->
                    JsonPrimitive(formatTime(c.text("epochMs").toLong(), ZoneId.of(c.text("zone"))))
                },
            ),
        )
    }

    private fun JsonObject.weightUnit() = textOrNull("weightUnit")?.let(WeightUnit::of) ?: WeightUnit.KG

    private fun JsonObject.estimate() = textOrNull("estimate").toBoolean()
}
