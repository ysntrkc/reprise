package com.reprise.core.balance

import com.ibm.icu.text.Collator
import com.ibm.icu.util.ULocale
import com.reprise.core.CalendarDate
import com.reprise.core.MirrorRow
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.test.Test
import kotlin.test.assertEquals

class BalanceContractTest {
    private val collator = Collator.getInstance(ULocale.ROOT)
    private val names = Comparator<String> { a, b -> collator.compare(a, b) }

    @Test
    fun should_matchBalanceAndMuscleLabels_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "balance.json",
            mapOf(
                "computeBalance" to ::balance,
                "CANONICAL_MUSCLES" to { encoded(CANONICAL_MUSCLES) },
                "muscleLabel" to { encoded(muscleLabel(it.text("muscle"))) },
            ),
        )
    }

    private fun balance(case: JsonObject): JsonObject {
        val today = case.getValue("today").jsonObject
        val result =
            computeBalance(
                sessions = case.getValue("sessions").jsonArray.map { it.jsonObject.row() },
                exercisesById = case.getValue("exercises").jsonObject.mapValues { (_, row) -> row.jsonObject.row() },
                today =
                    CalendarDate(
                        year = today.text("year").toInt(),
                        month = today.text("month").toInt(),
                        day = today.text("day").toInt(),
                    ),
                window = BalanceWindow.entries.single { it.days == case.text("window").toInt() },
                names = names,
            )
        case["roundedSetsPerWeek"]?.let { rounded ->
            // The web parity test also checks toFixed(1) on the raw, ordered weekly totals.
            val figures = result.ranked.map { BigDecimal(it.setsPerWeek).setScale(1, RoundingMode.HALF_UP).toDouble() }
            assertEquals(rounded, encoded(figures), case.text("name"))
        }
        return buildJsonObject {
            put(
                "ranked",
                buildJsonArray {
                    result.ranked.forEach { (muscle, setsPerWeek) ->
                        add(
                            buildJsonObject {
                                put("muscle", muscle)
                                put("setsPerWeek", setsPerWeek)
                            },
                        )
                    }
                },
            )
            put("notTrained", encoded(result.notTrained))
            put("unattributedSetsPerWeek", result.unattributedSetsPerWeek)
            put("sessionsCounted", result.sessionsCounted)
        }
    }

    private fun JsonObject.row(): MirrorRow =
        MirrorRow(
            id = text("id"),
            data = getValue("data").jsonObject,
            version = text("version").toInt(),
            updatedAt = textOrNull("updatedAt"),
            deletedAt = textOrNull("deletedAt"),
        )
}
