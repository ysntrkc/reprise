package com.reprise.app.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DateRangePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.formatIsoDay
import com.reprise.core.stats.CUSTOM_RANGE_MESSAGES
import com.reprise.core.stats.METRIC_LABELS
import com.reprise.core.stats.RangePreset
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.validateCustomRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private val ranges = mapOf(RangePreset.THREE_MONTHS to "3M", RangePreset.ONE_YEAR to "1Y", RangePreset.ALL to "All")

@Composable
internal fun StatsControls(
    range: StatsRange,
    offered: List<Metric>,
    metric: Metric,
    onRange: (StatsRange) -> Unit,
    onMetric: (Metric) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        StatsRangeControls(range, onRange)
        if (offered.size > 1) {
            StatsChipGroup("Metric") {
                offered.forEach { choice ->
                    StatsChip(METRIC_LABELS.getValue(choice), metric == choice, { onMetric(choice) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsRangeControls(
    range: StatsRange,
    onRange: (StatsRange) -> Unit,
    modifier: Modifier = Modifier,
) {
    var choosingRange by rememberSaveable { mutableStateOf(false) }
    val custom = range as? StatsRange.Custom
    Column(modifier) {
        StatsChipGroup("Range") {
            ranges.forEach { (preset, label) ->
                val choice = StatsRange.Preset(preset)
                StatsChip(label, range == choice, { onRange(choice) })
            }
            StatsChip(custom?.label() ?: "Custom", custom != null, { choosingRange = true }, Icons.Rounded.DateRange)
        }
    }
    if (choosingRange) {
        val from = custom?.from?.let(LocalDate::parse)
        val to = custom?.to?.let(LocalDate::parse)
        val defaults = DatePickerDefaults.YearRange
        val picker =
            rememberDateRangePickerState(
                initialSelectedStartDateMillis = from?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
                initialSelectedEndDateMillis = to?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
                yearRange =
                    minOf(
                        defaults.first,
                        from?.year ?: defaults.first,
                    )..maxOf(defaults.last, to?.year ?: defaults.last),
            )
        CustomRangePicker(picker, onClose = { choosingRange = false }) { chosen ->
            choosingRange = false
            onRange(chosen)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomRangePicker(
    picker: DateRangePickerState,
    onClose: () -> Unit,
    onApply: (StatsRange.Custom) -> Unit,
) {
    val from = picker.selectedStartDateMillis?.let(::utcDay).orEmpty()
    val to = picker.selectedEndDateMillis?.let(::utcDay).orEmpty()
    val error = validateCustomRange(from, to)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close") }
                    TextButton(
                        enabled = error == null,
                        onClick = { onApply(StatsRange.Custom(from, to)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Apply") }
                }
                DateRangePicker(
                    state = picker,
                    modifier = Modifier.weight(1f),
                    title = {
                        Text(
                            "Custom range",
                            Modifier.padding(start = 24.dp).semantics { heading() },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    headline = {
                        val text =
                            if (error == null) {
                                StatsRange.Custom(from, to).label(includeYear = false)
                            } else {
                                CUSTOM_RANGE_MESSAGES.getValue(error)
                            }
                        Text(
                            text,
                            Modifier.padding(start = 24.dp, top = 8.dp),
                            style = MaterialTheme.typography.headlineMedium,
                        )
                    },
                    showModeToggle = false,
                )
            }
        }
    }
}

private fun utcDay(millis: Long): String =
    Instant
        .ofEpochMilli(millis)
        .atOffset(ZoneOffset.UTC)
        .toLocalDate()
        .toString()

private fun StatsRange.Custom.label(includeYear: Boolean = true): String {
    val start = formatIsoDay(from).replace(" Sept ", " Sep ")
    val end = formatIsoDay(to).replace(" Sept ", " Sep ")
    if (from.substringBefore('-') != to.substringBefore('-')) return "$start – $end"
    return "${start.substringBeforeLast(' ')} – ${if (includeYear) end else end.substringBeforeLast(' ')}"
}

@Composable
private fun StatsChipGroup(
    label: String,
    content: @Composable () -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth().semantics {
            isTraversalGroup = true
            contentDescription = label
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun StatsChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = if (selected) Icons.Rounded.Check else null,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text) },
        leadingIcon = icon?.let { { Icon(it, contentDescription = null) } },
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp),
    )
}
