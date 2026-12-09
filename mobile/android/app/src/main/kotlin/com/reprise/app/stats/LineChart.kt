package com.reprise.app.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.reprise.core.formatIsoDay
import com.reprise.core.stats.ChartBox
import com.reprise.core.stats.ChartLayout
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.LabelAnchor
import com.reprise.core.stats.Padding
import com.reprise.core.stats.chartSummary
import com.reprise.core.stats.formatEstimate
import com.reprise.core.stats.formatNumber
import com.reprise.core.stats.formatValue
import com.reprise.core.stats.layoutChart
import com.reprise.core.stats.nearestIndex
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.toDisplay

private const val HEIGHT_DP = 208.0
private const val LABEL_GAP_DP = 8.0
private const val MIN_LEFT_DP = 36.0

@Composable
internal fun LineChart(
    points: List<ChartPoint>,
    unit: String,
    label: String,
    selectedIndex: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    weightUnit: WeightUnit = WeightUnit.KG,
    itemNoun: String = "session",
    estimate: Boolean = false,
) {
    if (points.isEmpty()) return
    val displayPoints =
        remember(points, unit, weightUnit) {
            if (unit == "kg") points.map { it.copy(value = toDisplay(it.value, weightUnit)) } else points
        }
    val description =
        remember(points, unit, label, weightUnit, itemNoun, estimate) {
            chartSummary(label, points.map { it.value }, unit, itemNoun, weightUnit, estimate)
        }
    val typography = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    val colors = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth.value.toDouble()
        val layout =
            remember(displayPoints, width, typography, textMeasurer, density) {
                val padding = Padding(top = 8.0, right = 8.0, bottom = 28.0, left = MIN_LEFT_DP)
                val box = ChartBox(width, HEIGHT_DP, padding)
                val initial = layoutChart(displayPoints, box)
                val tickSizes =
                    initial.yTicks.map { tick ->
                        val labelText = formatNumber(tick.value)
                        textMeasurer.measure(labelText, style = typography).size
                    }
                val left = with(density) { tickSizes.maxOf { it.width }.toDp().value } + LABEL_GAP_DP
                val halfHeight = with(density) { tickSizes.maxOf { it.height }.toDp().value } / 2.0
                layoutChart(
                    displayPoints,
                    box.copy(
                        padding =
                            padding.copy(
                                left = left.coerceIn(MIN_LEFT_DP, maxOf(MIN_LEFT_DP, width / 2)),
                                top = maxOf(padding.top, halfHeight),
                                bottom = maxOf(padding.bottom, halfHeight * 3 + LABEL_GAP_DP),
                            ),
                    ),
                )
            }
        val dragging = remember(layout) { mutableStateOf(false) }
        val select by rememberUpdatedState(onSelect)
        val currentSelection by rememberUpdatedState(selectedIndex)
        val haptic = LocalHapticFeedback.current
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(HEIGHT_DP.dp)
                .semantics {
                    role = Role.Image
                    contentDescription = description
                    val from = selectedIndex ?: points.lastIndex
                    points.getOrNull(from)?.let { point ->
                        val value =
                            if (estimate && unit == "kg") {
                                formatEstimate(point.value, weightUnit)
                            } else {
                                formatValue(point.value, unit, weightUnit)
                            }
                        stateDescription = "${formatIsoDay(point.date)} selected, $value"
                    }
                    customActions =
                        listOf(
                            pointAction("Previous point", from - 1, points.indices, onSelect),
                            pointAction("Next point", from + 1, points.indices, onSelect),
                        )
                }.pointerInput(layout) {
                    detectTapGestures { offset ->
                        nearestIndex(
                            layout,
                            offset.x
                                .toDp()
                                .value
                                .toDouble(),
                        )?.let(select)
                    }
                }.pointerInput(layout, haptic) {
                    var lastIndex: Int? = null
                    detectHorizontalDragGestures(
                        onDragStart = {
                            lastIndex = currentSelection
                            dragging.value = true
                        },
                        onDragEnd = { dragging.value = false },
                        onDragCancel = { dragging.value = false },
                    ) { change, _ ->
                        change.consume()
                        val index =
                            nearestIndex(
                                layout,
                                change.position.x
                                    .toDp()
                                    .value
                                    .toDouble(),
                            )
                        if (index != null && index != lastIndex) {
                            lastIndex = index
                            select(index)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                },
        ) {
            drawAxes(layout, textMeasurer, typography, colors.outlineVariant, colors.onSurfaceVariant)
            drawSeries(
                layout,
                selectedIndex,
                dragging.value,
                colors.primary,
                colors.surface,
                colors.onPrimaryContainer,
                colors.onSurfaceVariant,
            )
        }
    }
}

private fun pointAction(
    label: String,
    target: Int,
    indices: IntRange,
    select: (Int) -> Unit,
) = CustomAccessibilityAction(label) {
    if (target !in indices) {
        false
    } else {
        select(target)
        true
    }
}

private fun DrawScope.drawAxes(
    layout: ChartLayout,
    measurer: TextMeasurer,
    style: TextStyle,
    grid: Color,
    ink: Color,
) {
    for (tick in layout.yTicks) {
        val y = tick.y.dp.toPx()
        drawLine(
            grid,
            Offset(
                layout.plot.left.dp
                    .toPx(),
                y,
            ),
            Offset(
                layout.plot.right.dp
                    .toPx(),
                y,
            ),
            1.dp.toPx(),
        )
        val text = measurer.measure(formatNumber(tick.value), style = style)
        val right = (layout.plot.left - LABEL_GAP_DP).dp.toPx()
        drawText(text, color = ink, topLeft = Offset(right - text.size.width, y - text.size.height / 2f))
    }
    for (label in layout.xLabels) {
        val text = measurer.measure(label.label, style = style)
        val x = label.x.dp.toPx() - text.anchorOffset(label.anchor)
        val y = size.height - LABEL_GAP_DP.dp.toPx() / 2 - text.size.height
        drawText(text, color = ink, topLeft = Offset(x, y))
    }
}

private fun TextLayoutResult.anchorOffset(anchor: LabelAnchor): Float =
    when (anchor) {
        LabelAnchor.START -> 0f
        LabelAnchor.MIDDLE -> size.width / 2f
        LabelAnchor.END -> size.width.toFloat()
    }

private fun DrawScope.drawSeries(
    layout: ChartLayout,
    selectedIndex: Int?,
    dragging: Boolean,
    primary: Color,
    surface: Color,
    selectedStroke: Color,
    guide: Color,
) {
    val points = layout.points.map { Offset(it.x.dp.toPx(), it.y.dp.toPx()) }
    val selected = selectedIndex?.let(points::getOrNull)
    if (dragging && selected != null) {
        val dash = 3.dp.toPx()
        drawLine(
            guide,
            Offset(
                selected.x,
                layout.plot.top.dp
                    .toPx(),
            ),
            Offset(
                selected.x,
                layout.plot.bottom.dp
                    .toPx(),
            ),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
        )
    }
    if (points.size > 1) {
        val line = Path()
        line.moveTo(points.first().x, points.first().y)
        for (point in points.drop(1)) line.lineTo(point.x, point.y)
        drawPath(line, primary, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    points.forEach { point ->
        drawCircle(surface, 3.5.dp.toPx(), point)
        drawCircle(primary, 3.5.dp.toPx(), point, style = Stroke(2.dp.toPx()))
    }
    if (selected != null) {
        drawCircle(primary, 6.dp.toPx(), selected)
        drawCircle(selectedStroke, 6.dp.toPx(), selected, style = Stroke(3.dp.toPx()))
    }
}
