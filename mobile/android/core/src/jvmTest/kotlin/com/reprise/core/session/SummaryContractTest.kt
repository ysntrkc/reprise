package com.reprise.core.session

import com.reprise.core.MirrorRow
import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.stats.formatClock
import com.reprise.core.stats.formatNumber
import com.reprise.core.stats.formatSignedValue
import com.reprise.core.stats.formatValue
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

class SummaryContractTest {
    private fun JsonObject.session(key: String = "session"): Session = getValue(key).decoded()

    private fun JsonObject.sessions(key: String): List<Session> = getValue(key).decoded()

    private fun JsonObject.items(): List<HistoryItem> = getValue("entries").decoded()

    private fun JsonObject.unit(key: String = "unit") = WeightUnit.of(text(key))

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "estimatedOneRepMax" to
                { c -> JsonPrimitive(estimatedOneRepMax(c.d("weightKg"), c.getValue("reps").jsonPrimitive.int)) },
            "recordsForSet" to
                { c ->
                    encoded(
                        recordsForSet(
                            c.getValue("set").decoded(),
                            c.text("exerciseId"),
                            c.getValue("earlier").decoded(),
                        ),
                    )
                },
            "exerciseSets" to { c -> encoded(exerciseSets(c.session(), c.text("exerciseId"))) },
            // JSON has no NaN: an unreadable start is null.
            "sessionStart" to { c -> JsonPrimitive(sessionStart(c.session()).takeUnless { it.isNaN() }) },
            "poolFor" to { c ->
                encoded(
                    poolFor(
                        c.sessions("sessions"),
                        c.session("current"),
                        c.text("exerciseId"),
                        c.getValue("setIndex").jsonPrimitive.int,
                    ),
                )
            },
            "formatRecordValue" to { c -> JsonPrimitive(formatRecordValue(c.getValue("hit").decoded(), c.unit())) },
            "summarise" to { c -> encoded(summarise(c.session(), c.sessions("history"), c.unit())) },
            "bestWorkingSet" to { c -> encoded(bestWorkingSet(c.session(), c.text("exerciseId"))) },
            "filterSessions" to { c -> encoded(filterSessions(c.items(), c.getValue("criteria").decoded())) },
            "toHistory" to { c ->
                val rows =
                    c.getValue("rows").jsonArray.map { it.jsonObject }.map {
                        MirrorRow(
                            it.text("id"),
                            it.getValue("data").jsonObject,
                            it.getValue("version").jsonPrimitive.int,
                        )
                    }
                encoded(toHistory(rows))
            },
            "sessionTotals" to { c -> encoded(sessionTotals(c.session())) },
            "groupByWeek" to { c -> encoded(groupByWeek(c.items(), c.text("today"))) },
            "formatDuration" to { c -> JsonPrimitive(formatDuration(c.getValue("seconds").jsonPrimitive.intOrNull)) },
            "sessionDurationSeconds" to { c -> JsonPrimitive(sessionDurationSeconds(c.session())) },
            "formatValue" to { c -> JsonPrimitive(formatValue(c.d("value"), c.text("unit"), c.unit("weightUnit"))) },
            "formatSignedValue" to
                { c -> JsonPrimitive(formatSignedValue(c.d("value"), c.text("unit"), c.unit("weightUnit"))) },
            "formatNumber" to { c -> JsonPrimitive(formatNumber(c.d("value"))) },
            "clockDuration" to { c -> JsonPrimitive(formatClock(c.d("seconds"))) },
        )

    @Test
    fun should_findRecordsAndSummariseAsTheWebDoes_when_theSharedCasesRun() {
        runCases("session-summary.json", run)
    }

    @Test
    fun should_listAndTotalHistoryAsTheWebDoes_when_theSharedCasesRun() {
        runCases("session-history.json", run)
    }
}
