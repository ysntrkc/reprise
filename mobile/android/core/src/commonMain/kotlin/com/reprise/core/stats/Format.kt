package com.reprise.core.stats

import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.ProducingSet
import com.reprise.core.api.model.Trend
import com.reprise.core.jsRound
import com.reprise.core.units.LB_PER_KG
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.toDisplay
import kotlin.math.abs

/*
 * Figures as the PWA's stats formatting shows them: `Intl.NumberFormat('en-GB')` with at most two
 * decimals, grouped thousands. Port of `web/src/features/stats/format.ts`.
 */

private const val MINUS = "−"

/** [digits] plus one in the last place, as decimal text: "099" → "100". */
private fun increment(digits: String): String {
    val last = digits.indexOfLast { it != '9' }
    if (last < 0) return "1" + "0".repeat(digits.length)
    return digits.substring(0, last) + (digits[last] + 1) + "0".repeat(digits.length - last - 1)
}

/**
 * `Intl.NumberFormat('en-GB', { maximumFractionDigits: 2 })`. ICU rounds the shortest decimal that
 * reads back as [value], not its exact binary value, so `1.005` shows as `1.01`; halves go away from
 * zero.
 */
fun formatNumber(value: Double): String = formatDecimal(value, 2)

private fun formatDecimal(
    value: Double,
    places: Int,
): String {
    if (value.isNaN()) return "NaN"
    val negative = value < 0 || (value == 0.0 && 1 / value < 0)
    val x = abs(value)
    if (x.isInfinite()) return if (negative) "-∞" else "∞"
    // The JDK (19 and later) prints the shortest round-trip decimal, as JavaScript does.
    val parts = x.toString().split('E')
    val mantissa = parts[0]
    // Kotlin always prints a point: "1.0", "5.0E-4".
    var point = mantissa.indexOf('.') + (parts.getOrNull(1)?.toInt() ?: 0)
    var digits = mantissa.replace(".", "")
    if (point < 0) {
        digits = "0".repeat(-point) + digits
        point = 0
    }
    val end = point + places
    digits = digits.padEnd(end + 1, '0')
    val kept = digits.substring(0, end).let { if (digits[end] >= '5') increment(it) else it }
    val whole =
        kept
            .dropLast(places)
            .ifEmpty { "0" }
            .reversed()
            .chunked(3)
            .joinToString(",")
            .reversed()
    val fraction = kept.takeLast(places).trimEnd('0')
    return "${if (negative) "-" else ""}$whole${if (fraction.isEmpty()) "" else ".$fraction"}"
}

/** `m:ss`, or `h:mm:ss` from an hour. */
fun formatClock(totalSeconds: Double): String {
    val seconds = jsRound(totalSeconds).toLong()
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val rest = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$rest" else "$minutes:$rest"
}

/** A value by the server's own unit: kg (shown in [weightUnit]), km, s, reps or anything else. */
fun formatValue(
    value: Double,
    unit: String,
    weightUnit: WeightUnit = WeightUnit.KG,
): String =
    when (unit) {
        "kg" -> "${formatNumber(toDisplay(value, weightUnit))} ${weightUnit.label}"
        "km" -> "${formatNumber(value)} km"
        "s" -> formatClock(value)
        "reps" -> "${formatNumber(value)} ${if (value == 1.0) "rep" else "reps"}"
        else -> "${formatNumber(value)} $unit"
    }

/** Signed, uncoloured: a change carries no interpretation. */
fun formatSignedValue(
    value: Double,
    unit: String,
    weightUnit: WeightUnit = WeightUnit.KG,
): String = "${signOf(value)}${formatValue(abs(value), unit, weightUnit)}"

private fun signOf(value: Double): String =
    when {
        value > 0 -> "+"
        value < 0 -> MINUS
        else -> ""
    }

fun formatEstimate(
    kg: Double,
    weightUnit: WeightUnit,
): String = "${formatNumber(estimateFigure(kg, weightUnit))} ${weightUnit.label}"

private fun estimateFigure(
    kg: Double,
    weightUnit: WeightUnit,
): Double = if (weightUnit == WeightUnit.KG) jsRound(kg * 2) / 2 else jsRound(kg * LB_PER_KG)

/** Two estimates as one range, each end rounded as [formatEstimate] rounds; one figure when they meet. */
fun formatEstimateRange(
    lowKg: Double,
    highKg: Double,
    weightUnit: WeightUnit,
): String {
    val low = estimateFigure(lowKg, weightUnit)
    val high = estimateFigure(highKg, weightUnit)
    val figures = if (low == high) formatNumber(low) else "${formatNumber(low)}–${formatNumber(high)}"
    return "$figures ${weightUnit.label}"
}

fun formatPercent(value: Double): String = "${signOf(value)}${formatDecimal(abs(value), 1)} %"

fun formatTrend(
    trend: Trend,
    unit: String,
    weightUnit: WeightUnit = WeightUnit.KG,
    estimate: Boolean = false,
): String {
    val change = requireNotNull(trend.totalChange)
    val percent = trend.totalChangePercent?.let { " (${formatPercent(it)})" }.orEmpty()
    val signed =
        if (estimate && unit == "kg") {
            "${signOf(change)}${formatEstimate(abs(change), weightUnit)}"
        } else {
            formatSignedValue(change, unit, weightUnit)
        }
    return "$signed$percent over range"
}

fun formatRecordValue(
    record: PersonalRecordResponse,
    weightUnit: WeightUnit,
): String {
    val value = requireNotNull(record.value)
    val unit = requireNotNull(record.unit)
    return formatStatsValue(value, unit, weightUnit, record.recordType == PersonalRecordResponse.RecordType.EST_1_RM)
}

fun formatProducingSet(
    set: ProducingSet,
    weightUnit: WeightUnit = WeightUnit.KG,
): String? {
    val load = set.weightKg?.let { formatValue(it, "kg", weightUnit) + if (set.perSide == true) " per side" else "" }
    val reps = set.reps
    val duration = set.durationSeconds?.toDouble()?.let(::formatClock)
    val distance = set.distanceKm?.let { formatValue(it, "km") }
    return when {
        load != null && reps != null -> "$load × $reps"
        load != null -> load
        reps != null -> if (reps == 1) "1 rep" else "$reps reps"
        distance != null && duration != null -> "$distance in $duration"
        else -> duration ?: distance
    }
}

private fun formatStatsValue(
    value: Double,
    unit: String,
    weightUnit: WeightUnit,
    estimate: Boolean,
): String = if (estimate && unit == "kg") formatEstimate(value, weightUnit) else formatValue(value, unit, weightUnit)

/** Accessible chart wording, over the values in plot order. */
fun chartSummary(
    metricLabel: String,
    values: List<Double>,
    unit: String,
    itemNoun: String = "session",
    weightUnit: WeightUnit = WeightUnit.KG,
    estimate: Boolean = false,
): String {
    if (values.isEmpty()) return "$metricLabel, no ${itemNoun}s"
    val first = formatStatsValue(values.first(), unit, weightUnit, estimate)
    if (values.size == 1) return "$metricLabel, 1 $itemNoun, $first"
    val last = formatStatsValue(values.last(), unit, weightUnit, estimate)
    return "$metricLabel over ${values.size} ${itemNoun}s, from $first to $last"
}

fun unsyncedMessage(count: Int): String =
    if (count == 1) {
        "1 session on this device isn't synced yet and isn't counted."
    } else {
        "$count sessions on this device aren't synced yet and aren't counted."
    }
