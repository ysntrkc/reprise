package com.reprise.app.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.app.recovery.StrengthAfterBreakCard
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.formatIsoDay
import com.reprise.core.recovery.StrengthAfterBreak
import com.reprise.core.stats.RECORD_LABELS
import com.reprise.core.stats.STATS_MESSAGES
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.formatProducingSet
import com.reprise.core.stats.formatRecordValue
import com.reprise.core.stats.inRecordOrder
import com.reprise.core.stats.unsyncedMessage
import com.reprise.core.units.WeightUnit
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsExerciseScreen(
    state: StatsExerciseState,
    unsynced: Int,
    unit: WeightUnit,
    afterBreak: StrengthAfterBreak = StrengthAfterBreak.None,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onRange: (StatsRange) -> Unit,
    onMetric: (Metric) -> Unit,
    onSelect: (Int) -> Unit,
    onOpenSession: (String) -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val records = state.records as? StatsView.Ready
    val progression = if (state.metric == null) null else state.progression as? StatsView.Ready
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(state.recordList.firstOrNull()?.exerciseName ?: "Stats", Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Stats")
                }
            },
        )
        LazyColumn(Modifier.weight(1f)) {
            if (unsynced > 0) item { StatsNotice(Icons.Rounded.CloudUpload, unsyncedMessage(unsynced)) }
            // Read from the mirror, so it stays while the server's records are unavailable.
            if (afterBreak != StrengthAfterBreak.None) {
                item(key = "after-break") { StrengthAfterBreakCard(afterBreak, unit) }
            }
            if (records == null) {
                item { StatsFallback(state.records, onRetry) }
            } else {
                if (state.metric !=
                    null
                ) {
                    item(
                        key = "controls",
                    ) { StatsControls(state.range, state.offered, state.metric, onRange, onMetric) }
                }
                item { StatsStaleNotice(listOfNotNull(state.records, progression), zone, onRetry) }
                when {
                    state.recordList.isEmpty() -> {
                        item { StatusCard(STATS_MESSAGES.getValue("NO_HISTORY"), Icons.Rounded.EventBusy) }
                    }

                    state.metric != null && progression == null -> {
                        item { StatsFallback(state.progression, onRetry) }
                    }

                    progression != null && state.points.isEmpty() -> {
                        item { StatusCard(STATS_MESSAGES.getValue("EMPTY_RANGE"), Icons.Rounded.EventBusy) }
                    }

                    progression != null -> {
                        progressionPanel(progression, state.selectedIndex, unit, onSelect, onOpenSession)
                    }
                }
                if (state.recordList.isNotEmpty()) {
                    item { StatsSectionHeading("Records") }
                    items(inRecordOrder(state.recordList)) { record ->
                        RecordSessionRow(
                            record,
                            unit,
                            records.refreshing,
                        ) { onOpenSession(requireNotNull(record.sessionId)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatsSectionHeading(
    text: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
        count?.let { MutedText(it.toString()) }
    }
}

@Composable
private fun RecordSessionRow(
    record: PersonalRecordResponse,
    unit: WeightUnit,
    refreshing: Boolean,
    onClick: () -> Unit,
) {
    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .alpha(if (refreshing) 0.6f else 1f)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                RECORD_LABELS.getValue(requireNotNull(record.recordType)),
                style = MaterialTheme.typography.titleMedium,
            )
            val produced = record.producingSet?.let { formatProducingSet(it, unit) }
            val day = formatIsoDay(requireNotNull(record.achievedOn))
            MutedText(if (produced == null) day else "$day · $produced")
        }
        Text(
            formatRecordValue(record, unit),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
        StatsIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight)
    }
}
