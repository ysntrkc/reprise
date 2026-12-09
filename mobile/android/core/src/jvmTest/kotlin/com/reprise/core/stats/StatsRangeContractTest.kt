package com.reprise.core.stats

import com.reprise.core.CalendarDate
import com.reprise.core.dayNumber
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.minusMonths
import com.reprise.core.parseIsoDate
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.toIsoDate
import com.reprise.core.todayIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsRangeContractTest {
    @Test
    fun should_validateAndResolveRanges_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "stats-range.json",
            mapOf(
                "validateCustomRange" to { c ->
                    JsonPrimitive(validateCustomRange(c.text("from"), c.text("to"))?.value)
                },
                "CUSTOM_RANGE_MESSAGES" to { encoded(CUSTOM_RANGE_MESSAGES.mapKeys { it.key.value }) },
                "rangeFromParams" to { c -> rangeFromParams(c.getValue("params").decoded()).asJson() },
                "writeRange" to { c ->
                    val original = c.getValue("params").decoded<Map<String, String>>()
                    val params = original.toMutableMap()
                    val result = writeRange(params, c.getValue("range").jsonObject.toRange())
                    assertEquals(original, params)
                    encoded(result)
                },
                "queryBounds" to { c ->
                    val bounds = queryBounds(c.getValue("range").jsonObject.toRange(), c.date("today"))
                    encoded(mapOf("from" to bounds.from, "to" to bounds.to))
                },
                "minusMonths" to { c -> minusMonths(c.date("date"), c.text("months").toInt()).asJson() },
                "parseIsoDate" to { c -> parseIsoDate(c.text("value")).asJson() },
                "toIsoDate" to { c -> JsonPrimitive(toIsoDate(c.date("date"))) },
                "dayNumber" to { c -> JsonPrimitive(dayNumber(c.date("date")) - dayNumber(c.date("since"))) },
                "todayIn" to { c -> todayIn(Instant.parse(c.text("instant")), ZoneId.of(c.text("zone"))).asJson() },
            ),
        )
    }

    private fun StatsRange.asJson() =
        when (this) {
            is StatsRange.Custom -> encoded(mapOf("kind" to "custom", "from" to from, "to" to to))
            is StatsRange.Preset -> encoded(mapOf("kind" to "preset", "preset" to preset.value))
        }

    private fun JsonObject.toRange() =
        when (text("kind")) {
            "custom" -> StatsRange.Custom(text("from"), text("to"))
            "preset" -> StatsRange.Preset(RangePreset.entries.single { it.value == text("preset") })
            else -> error("Unknown range kind: ${text("kind")}")
        }
}

internal fun JsonObject.date(key: String): CalendarDate {
    val fields = getValue(key).jsonObject
    return CalendarDate(fields.text("year").toInt(), fields.text("month").toInt(), fields.text("day").toInt())
}

private fun CalendarDate?.asJson() =
    encoded(this?.let { mapOf("year" to it.year, "month" to it.month, "day" to it.day) })
