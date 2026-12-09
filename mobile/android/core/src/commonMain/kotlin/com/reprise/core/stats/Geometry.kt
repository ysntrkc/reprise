package com.reprise.core.stats

import com.reprise.core.dayNumber
import com.reprise.core.formatIsoDay
import com.reprise.core.parseIsoDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

const val MAX_TICKS = 5

// Absorbs floating-point error in value / step at a tick boundary.
private const val EPSILON = 1e-9
private const val PAD_RATIO = 0.1
private const val FLAT_PAD_MIN = 1.0

data class Padding(
    val top: Double,
    val right: Double,
    val bottom: Double,
    val left: Double,
)

data class ChartBox(
    val width: Double,
    val height: Double,
    val padding: Padding,
)

data class PlotArea(
    val left: Double,
    val right: Double,
    val top: Double,
    val bottom: Double,
)

data class ChartPoint(
    val date: String,
    val value: Double,
)

data class PlottedPoint(
    val date: String,
    val value: Double,
    val x: Double,
    val y: Double,
    val index: Int,
)

data class YTick(
    val value: Double,
    val y: Double,
)

enum class LabelAnchor { START, MIDDLE, END }

data class XLabel(
    val label: String,
    val x: Double,
    val anchor: LabelAnchor,
)

data class ChartLayout(
    val plot: PlotArea,
    val points: List<PlottedPoint>,
    val yTicks: List<YTick>,
    val xLabels: List<XLabel>,
)

/** Heckbert's nice number: 1, 2, 5 or 10 times a power of ten. */
private fun niceNumber(
    value: Double,
    round: Boolean,
): Double {
    val magnitude = 10.0.pow(floor(log10(value)))
    val fraction = value / magnitude
    val nice =
        if (round) {
            when {
                fraction < 1.5 -> 1
                fraction < 3 -> 2
                fraction < 7 -> 5
                else -> 10
            }
        } else {
            when {
                fraction <= 1 -> 1
                fraction <= 2 -> 2
                fraction <= 5 -> 5
                else -> 10
            }
        }
    return nice * magnitude
}

private fun nextNiceStep(step: Double): Double {
    val magnitude = 10.0.pow(floor(log10(step) + EPSILON))
    val fraction = step / magnitude
    val next =
        when {
            fraction < 1.5 -> 2
            fraction < 3.5 -> 5
            else -> 10
        }
    return next * magnitude
}

private fun tickIndexRange(
    min: Double,
    max: Double,
    step: Double,
): Pair<Double, Double> = floor(min / step + EPSILON) to ceil(max / step - EPSILON)

/** Clean tick values covering [min] to [max]. Requires max > min. */
fun niceTicks(
    min: Double,
    max: Double,
    maxTicks: Int = MAX_TICKS,
): List<Double> {
    var step = niceNumber(niceNumber(max - min, round = false) / (maxTicks - 1), round = true)
    var (first, last) = tickIndexRange(min, max, step)
    while (last - first + 1 > maxTicks) {
        step = nextNiceStep(step)
        val indices = tickIndexRange(min, max, step)
        first = indices.first
        last = indices.second
    }
    val scale = 10.0.pow(maxOf(0.0, -floor(log10(step) + EPSILON)))
    return List((last - first + 1).toInt()) { offset -> round((first + offset) * step * scale) / scale }
}

fun paddedDomain(values: List<Double>): Pair<Double, Double> {
    val min = values.minOrNull() ?: Double.POSITIVE_INFINITY
    val max = values.maxOrNull() ?: Double.NEGATIVE_INFINITY
    val span = max - min
    val pad = if (span == 0.0) maxOf(abs(max) * PAD_RATIO, FLAT_PAD_MIN) else span * PAD_RATIO
    val low = if (min >= 0) maxOf(0.0, min - pad) else min - pad
    return low to max + pad
}

/** Plots points in caller order, including points that share a date. */
fun layoutChart(
    points: List<ChartPoint>,
    box: ChartBox,
    domain: Pair<Double, Double>? = null,
): ChartLayout {
    val plot =
        PlotArea(
            left = box.padding.left,
            right = box.width - box.padding.right,
            top = box.padding.top,
            bottom = box.height - box.padding.bottom,
        )
    if (points.isEmpty()) return ChartLayout(plot, emptyList(), emptyList(), emptyList())

    val (low, high) = domain ?: paddedDomain(points.map { it.value })
    val ticks = niceTicks(low, high)
    val yMin = ticks.firstOrNull() ?: low
    val yMax = ticks.lastOrNull() ?: high

    fun y(value: Double) = plot.bottom - ((value - yMin) / (yMax - yMin)) * (plot.bottom - plot.top)

    val days = points.map { dayNumber(checkNotNull(parseIsoDate(it.date)) { "Not a calendar date: ${it.date}" }) }
    val firstDay = days.min()
    val lastDay = days.max()
    val single = firstDay == lastDay
    val centre = (plot.left + plot.right) / 2

    fun x(day: Long): Double {
        if (single) return centre
        val fraction = (day - firstDay).toDouble() / (lastDay - firstDay)
        return plot.left + fraction * (plot.right - plot.left)
    }

    val firstLabel = formatIsoDay(points.first().date)
    val labels =
        if (single) {
            listOf(XLabel(firstLabel, centre, LabelAnchor.MIDDLE))
        } else {
            listOf(
                XLabel(firstLabel, plot.left, LabelAnchor.START),
                XLabel(formatIsoDay(points.last().date), plot.right, LabelAnchor.END),
            )
        }
    return ChartLayout(
        plot,
        points.mapIndexed { index, point ->
            PlottedPoint(point.date, point.value, x(days[index]), y(point.value), index)
        },
        ticks.map { YTick(it, y(it)) },
        labels,
    )
}

/** The closest point by x, preferring the later point on a tie. */
fun nearestIndex(
    layout: ChartLayout,
    x: Double,
): Int? =
    layout.points
        .fold<PlottedPoint, PlottedPoint?>(null) { closest, point ->
            if (closest == null || abs(point.x - x) <= abs(closest.x - x)) point else closest
        }?.index
