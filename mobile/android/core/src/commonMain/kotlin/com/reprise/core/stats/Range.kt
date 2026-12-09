package com.reprise.core.stats

import com.reprise.core.CalendarDate
import com.reprise.core.dayNumber
import com.reprise.core.minusMonths
import com.reprise.core.parseIsoDate
import com.reprise.core.toIsoDate

enum class RangePreset(
    val value: String,
    internal val monthsBack: Int?,
) {
    THREE_MONTHS("3m", 3),
    ONE_YEAR("1y", 12),
    ALL("all", null),
}

sealed interface StatsRange {
    data class Preset(
        val preset: RangePreset,
    ) : StatsRange

    data class Custom(
        val from: String,
        val to: String,
    ) : StatsRange
}

val DEFAULT_RANGE = StatsRange.Preset(RangePreset.ALL)

enum class CustomRangeError(
    val value: String,
) {
    MISSING("missing"),
    INVALID("invalid"),
    INVERTED("inverted"),
}

val CUSTOM_RANGE_MESSAGES: Map<CustomRangeError, String> =
    mapOf(
        CustomRangeError.MISSING to "Choose both dates.",
        CustomRangeError.INVALID to "Enter valid dates.",
        CustomRangeError.INVERTED to "The start date must be on or before the end date.",
    )

fun validateCustomRange(
    from: String,
    to: String,
): CustomRangeError? {
    if (from.isEmpty() || to.isEmpty()) return CustomRangeError.MISSING
    val start = parseIsoDate(from) ?: return CustomRangeError.INVALID
    val end = parseIsoDate(to) ?: return CustomRangeError.INVALID
    return if (dayNumber(start) > dayNumber(end)) CustomRangeError.INVERTED else null
}

fun rangeFromParams(params: Map<String, String>): StatsRange {
    val range = params["range"]
    if (range == "custom") {
        val from = params["from"].orEmpty()
        val to = params["to"].orEmpty()
        if (validateCustomRange(from, to) == null) return StatsRange.Custom(from, to)
    }
    return RangePreset.entries.firstOrNull { it.value == range }?.let(StatsRange::Preset) ?: DEFAULT_RANGE
}

fun writeRange(
    params: Map<String, String>,
    range: StatsRange,
): Map<String, String> {
    val next = params - listOf("range", "from", "to")
    return when (range) {
        is StatsRange.Custom -> next + mapOf("range" to "custom", "from" to range.from, "to" to range.to)
        is StatsRange.Preset -> if (range == DEFAULT_RANGE) next else next + ("range" to range.preset.value)
    }
}

data class QueryBounds(
    val from: String?,
    val to: String?,
)

fun queryBounds(
    range: StatsRange,
    today: CalendarDate,
): QueryBounds =
    when (range) {
        is StatsRange.Custom -> {
            QueryBounds(range.from, range.to)
        }

        is StatsRange.Preset -> {
            val months = range.preset.monthsBack
            if (months == null) {
                QueryBounds(null, null)
            } else {
                QueryBounds(toIsoDate(minusMonths(today, months)), toIsoDate(today))
            }
        }
    }
