package com.reprise.app.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.theme.StatsDisplayNumbers
import com.reprise.core.api.model.ProgressionPoint
import com.reprise.core.api.model.ProgressionResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.formatIsoDay
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.METRIC_LABELS
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.formatEstimate
import com.reprise.core.stats.formatPercent
import com.reprise.core.stats.formatTrend
import com.reprise.core.stats.formatValue
import com.reprise.core.units.WeightUnit

internal fun LazyListScope.progressionPanel(
    state: StatsView.Ready<ProgressionResponse>,
    selectedIndex: Int?,
    weightUnit: WeightUnit,
    onSelect: (Int) -> Unit,
    onOpenSession: (String) -> Unit,
) {
    val series = state.data
    val points = series.points.orEmpty()
    val unit = requireNotNull(series.unit)
    val metric = METRIC_LABELS.getValue(requireNotNull(series.metric))
    val estimate = series.metric == Metric.EST_ONE_REP_MAX && unit == "kg"
    val modifier = Modifier.alpha(if (state.refreshing) 0.6f else 1f)
    val value: (
        Double,
    ) -> String = { if (estimate) formatEstimate(it, weightUnit) else formatValue(it, unit, weightUnit) }
    item {
        Column(
            modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            selectedIndex?.let { index ->
                val trend = series.trend?.let { formatTrend(it, unit, weightUnit, estimate) }
                ProgressionHero(points[index], value(requireNotNull(points[index].value)), trend)
            }
            val chart =
                remember(points) { points.map { ChartPoint(requireNotNull(it.date), requireNotNull(it.value)) } }
            LineChart(chart, unit, metric, selectedIndex, onSelect, weightUnit = weightUnit, estimate = estimate)
        }
    }
    item { StatsSectionHeading("Sessions", modifier, points.size) }
    item {
        val style = MaterialTheme.typography.bodySmall
        SessionTableRow("Date", metric, "Change", modifier.heightIn(min = 32.dp), style)
    }
    items(points.size) { row ->
        val index = points.lastIndex - row
        val point = points[index]
        val picked = index == selectedIndex
        val background = if (picked) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        SessionTableRow(
            formatIsoDay(requireNotNull(point.date)),
            value(requireNotNull(point.value)),
            point.changePercent?.let(::formatPercent) ?: "—",
            modifier
                .fillMaxWidth()
                .background(background)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { onOpenSession(requireNotNull(point.sessionId)) }
                .semantics { selected = picked },
            MaterialTheme.typography.bodyMedium,
            highlightValue = true,
        )
    }
}

@Composable
private fun ProgressionHero(
    point: ProgressionPoint,
    value: String,
    trend: String?,
) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        val unitStyle =
            MaterialTheme.typography.titleLarge.toSpanStyle().copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        Text(
            buildAnnotatedString {
                append(value.substringBefore(' '))
                if (' ' in value) {
                    withStyle(unitStyle) { append(" " + value.substringAfter(' ')) }
                }
            },
            style =
                MaterialTheme.typography.displayLarge.copy(
                    fontFamily = StatsDisplayNumbers,
                    fontFeatureSettings = "tnum",
                ),
            fontWeight = FontWeight.Bold,
        )
        val date = formatIsoDay(requireNotNull(point.date))
        MutedText(point.changePercent?.let { "$date · ${formatPercent(it)}" } ?: date)
        trend?.let { MutedText(it) }
    }
}

@Composable
private fun SessionTableRow(
    date: String,
    value: String,
    change: String,
    modifier: Modifier,
    style: TextStyle,
    highlightValue: Boolean = false,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            date,
            Modifier.weight(1.4f),
            color = if (highlightValue) MaterialTheme.colorScheme.onSurface else muted,
            style = style,
        )
        Text(
            value,
            Modifier.weight(1f),
            color = if (highlightValue) MaterialTheme.colorScheme.onSurface else muted,
            fontWeight = if (highlightValue) FontWeight.SemiBold else null,
            style = style.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.End,
        )
        Text(
            change,
            Modifier.weight(1f),
            color = muted,
            style = style.copy(fontFeatureSettings = "tnum"),
            textAlign = TextAlign.End,
        )
    }
}
