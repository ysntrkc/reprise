package com.reprise.app.measurement

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.stats.LineChart
import com.reprise.app.stats.MutedText
import com.reprise.app.stats.StatsNotice
import com.reprise.app.stats.StatsStaleNotice
import com.reprise.app.stats.StatusCard
import com.reprise.core.api.model.BodyMeasurementResponse
import com.reprise.core.formatIsoDay
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.formatValue
import com.reprise.core.units.WeightUnit
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

internal const val MEASUREMENTS_OFFLINE = "Measurements need a connection."

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MeasurementsScreen(
    model: MeasurementsViewModel,
    unit: WeightUnit,
    zone: ZoneId,
    clock: () -> Instant,
    onBack: () -> Unit,
) {
    val list by model.list.collectAsStateWithLifecycle()
    val trend by model.trend.collectAsStateWithLifecycle()
    val field by model.field.collectAsStateWithLifecycle()
    val connected by model.connected.collectAsStateWithLifecycle()
    val open: (BodyMeasurementResponse?) -> Unit = { row ->
        model.openEditor(
            row,
            clock()
                .toJavaInstant()
                .atZone(zone)
                .toLocalDate()
                .toString(),
        )
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Body measurements", Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Stats")
                }
            },
            actions = {
                FilledTonalButton(
                    onClick = { open(null) },
                    modifier =
                        Modifier.heightIn(min = 48.dp).padding(end = 12.dp).semantics {
                            contentDescription = "Add measurement"
                        },
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Text("Add")
                }
            },
        )
        MeasurementList(list, trend, field, unit, zone, connected, model, open)
    }
    model.editor?.let { editor ->
        MeasurementSheet(
            editor,
            unit,
            connected,
            onClose = model::closeEditor,
            onSave = { model.save(unit) },
            onDelete = model::delete,
        )
    }
}

@Composable
private fun MeasurementList(
    list: StatsView<MeasurementPages>,
    trend: StatsView<MeasurementTrend>,
    field: MeasurementField,
    unit: WeightUnit,
    zone: ZoneId,
    connected: Boolean,
    model: MeasurementsViewModel,
    onOpen: (BodyMeasurementResponse?) -> Unit,
) {
    val ready = list as? StatsView.Ready
    val pages = ready?.data
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            MeasurementStatus(listOf(list, trend), zone, model::retry)
        }
        item {
            MeasurementChart(trend, field, unit, model::selectField)
        }
        if (pages != null) {
            if (pages.items.isEmpty()) {
                item { StatusCard("No measurements yet. Add your first.", Icons.Rounded.Straighten) }
            } else {
                item { MeasurementListHeading() }
                items(pages.items, key = { checkNotNull(it.id) }) { row ->
                    MeasurementRow(row, unit, onClick = { onOpen(row) })
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                }
            }
            if (pages.cursor != null) {
                item {
                    OutlinedButton(
                        onClick = model::loadMore,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp),
                        enabled = connected && !ready.refreshing,
                    ) {
                        Text("Load older measurements")
                    }
                }
            }
        }
    }
}

@Composable
private fun MeasurementStatus(
    states: List<StatsView<*>>,
    zone: ZoneId,
    onRetry: () -> Unit,
) {
    val failure = states.filterIsInstance<StatsView.Failed>().firstOrNull()
    when {
        states.any { it is StatsView.Ready && it.staleSince != null } -> {
            StatsStaleNotice(states, zone, onRetry)
        }

        states.any { it is StatsView.NeedsConnection } -> {
            StatsNotice(Icons.Rounded.CloudOff, MEASUREMENTS_OFFLINE)
        }

        failure != null -> {
            StatsNotice(Icons.Rounded.SyncProblem, failure.message, onRetry)
        }

        states.any { it is StatsView.NotFound } -> {
            StatsNotice(Icons.Rounded.SyncProblem, "Couldn't reach Reprise.", onRetry)
        }
    }
    if (states.any { it is StatsView.Loading || (it is StatsView.Ready && it.refreshing) }) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun MeasurementChart(
    trend: StatsView<MeasurementTrend>,
    field: MeasurementField,
    unit: WeightUnit,
    onField: (MeasurementField) -> Unit,
) {
    var selectedDate by remember(field) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Trend",
            Modifier.padding(horizontal = 16.dp).semantics { heading() },
            style = MaterialTheme.typography.labelLarge,
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).semantics {
                contentDescription = "Measurement field"
            },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MeasurementField.entries.forEach { candidate ->
                FilterChip(
                    selected = candidate == field,
                    onClick = { onField(candidate) },
                    label = { Text(candidate.label) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon =
                        if (candidate == field) {
                            { Icon(Icons.Rounded.Check, contentDescription = null) }
                        } else {
                            null
                        },
                )
            }
        }
        val series = (trend as? StatsView.Ready)?.data ?: return@Column
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (series.unreadable > 0) {
                val noun = if (series.unreadable == 1) "point" else "points"
                MutedText("${series.unreadable} measurement $noun could not be read.")
            }
            if (series.points.size < 2) {
                MutedText("Add another value to see a trend.")
            } else {
                val index =
                    series.points.indexOfFirst { it.date == selectedDate }.takeIf { it >= 0 } ?: series.points.lastIndex
                val point = series.points[index]
                val value = formatValue(point.value, series.unit, unit)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(
                        value.substringBeforeLast(' '),
                        Modifier.clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Polite
                            this[SemanticsProperties.Text] = listOf(AnnotatedString(value))
                        },
                        style = MaterialTheme.typography.displaySmall,
                    )
                    Text(
                        value.substringAfterLast(' '),
                        Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                MutedText("${field.label} · ${formatIsoDay(point.date)}")
                LineChart(series.points, series.unit, field.label, index, {
                    selectedDate = series.points[it].date
                }, weightUnit = unit, itemNoun = "measurement")
            }
        }
    }
}

@Composable
private fun MeasurementListHeading() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Measurements", Modifier.semantics { heading() }, style = MaterialTheme.typography.labelLarge)
        MutedText("Newest first")
    }
}

@Composable
private fun MeasurementRow(
    row: BodyMeasurementResponse,
    unit: WeightUnit,
    onClick: () -> Unit,
) {
    val date = LocalDate.parse(row.measuredOn)
    val shown = formatIsoDay(date.toString())
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Edit measurement from $shown", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.width(40.dp).clearAndSetSemantics {}) {
            MutedText(date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK))
            Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.headlineSmall)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(shown, style = MaterialTheme.typography.titleMedium)
            MutedText(row.displayValues(unit))
            row.note?.let { MutedText(it) }
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
    }
}

internal fun BodyMeasurementResponse.displayValues(unit: WeightUnit): String =
    toDraft().values.entries.joinToString(" · ") { (field, value) ->
        "${field.label} ${formatValue(value, field.unit, unit)}"
    }
