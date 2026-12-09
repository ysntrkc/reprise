package com.reprise.core.stats

import com.ibm.icu.text.Collator
import com.ibm.icu.util.ULocale
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.textOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class StatsBoardContractTest {
    @Test
    fun should_offerMetricsAndOrderRecords_when_theSharedCasesRun() {
        // Given
        val collator = Collator.getInstance(ULocale.ROOT)

        // When / Then
        runCases(
            "stats-board.json",
            mapOf(
                "boardRows" to { c ->
                    encoded(
                        boardRows(c.records(), collator::compare).map { row ->
                            buildJsonObject {
                                put("exerciseId", row.exerciseId)
                                put("exerciseName", row.exerciseName)
                                put("latestAchievedOn", row.latestAchievedOn)
                                put("headline", encoded(row.headline.map { it.recordType }))
                            }
                        },
                    )
                },
                "offeredMetrics" to { c -> encoded(offeredMetrics(c.records())) },
                "resolveMetric" to { c ->
                    encoded(resolveMetric(c.textOrNull("requested"), c.getValue("offered").decoded<List<Metric>>()))
                },
                "inRecordOrder" to { c ->
                    val original = c.records()
                    val records = original.toMutableList()
                    val ordered = inRecordOrder(records)
                    assertEquals(original, records)
                    encoded(ordered.map { it.recordType })
                },
                "RECORD_LABELS" to { encoded(RECORD_LABELS.mapKeys { it.key.value }) },
                "METRIC_LABELS" to { encoded(METRIC_LABELS.mapKeys { it.key.value }) },
            ),
        )
    }

    private fun JsonObject.records(): List<PersonalRecordResponse> = getValue("records").decoded()
}
