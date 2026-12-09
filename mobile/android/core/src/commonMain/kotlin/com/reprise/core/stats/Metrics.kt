package com.reprise.core.stats

import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.PersonalRecordResponse.RecordType
import com.reprise.core.api.model.ProgressionResponse.Metric

val METRIC_LABELS: Map<Metric, String> =
    mapOf(
        Metric.EST_ONE_REP_MAX to "e1RM",
        Metric.TOP_SET_WEIGHT to "Top set",
        Metric.TOTAL_VOLUME to "Volume",
        Metric.DURATION to "Time",
        Metric.DISTANCE to "Distance",
    )

val RECORD_LABELS: Map<RecordType, String> =
    mapOf(
        RecordType.EST_1_RM to "e1RM",
        RecordType.MAX_WEIGHT to "Top weight",
        RecordType.MAX_VOLUME to "Volume",
        RecordType.MAX_DURATION to "Longest",
        RecordType.MAX_DISTANCE to "Farthest",
        RecordType.MAX_REPS to "Reps",
    )

private val METRIC_FOR_RECORD =
    mapOf(
        RecordType.EST_1_RM to Metric.EST_ONE_REP_MAX,
        RecordType.MAX_WEIGHT to Metric.TOP_SET_WEIGHT,
        RecordType.MAX_VOLUME to Metric.TOTAL_VOLUME,
        RecordType.MAX_DURATION to Metric.DURATION,
        RecordType.MAX_DISTANCE to Metric.DISTANCE,
    )

private val RECORD_ORDER = RECORD_LABELS.keys.toList()
private val METRIC_ORDER = METRIC_LABELS.keys.toList()
private const val HEADLINE_COUNT = 2

fun offeredMetrics(records: List<PersonalRecordResponse>): List<Metric> {
    val proven = records.mapNotNull { METRIC_FOR_RECORD[it.recordType] }.toSet()
    return METRIC_ORDER.filter(proven::contains)
}

fun resolveMetric(
    requested: String?,
    offered: List<Metric>,
): Metric? = offered.firstOrNull { it.value == requested } ?: offered.firstOrNull()

fun inRecordOrder(records: List<PersonalRecordResponse>): List<PersonalRecordResponse> =
    records.sortedBy { RECORD_ORDER.indexOf(it.recordType) }

data class BoardRow(
    val exerciseId: String,
    val exerciseName: String,
    val latestAchievedOn: String,
    val headline: List<PersonalRecordResponse>,
)

fun boardRows(
    records: List<PersonalRecordResponse>,
    names: Comparator<String>,
): List<BoardRow> =
    records
        .groupBy { requireNotNull(it.exerciseId) }
        .map { (exerciseId, group) ->
            BoardRow(
                exerciseId,
                requireNotNull(group.last().exerciseName),
                group.maxOf { requireNotNull(it.achievedOn) },
                inRecordOrder(group).take(HEADLINE_COUNT),
            )
        }.sortedWith(compareByDescending<BoardRow> { it.latestAchievedOn }.thenBy(names) { it.exerciseName })
