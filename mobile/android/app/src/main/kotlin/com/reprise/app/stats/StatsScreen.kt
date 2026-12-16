package com.reprise.app.stats

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.formatIsoDay
import com.reprise.core.formatTime
import com.reprise.core.stats.BoardRow
import com.reprise.core.stats.RECORD_LABELS
import com.reprise.core.stats.STATS_MESSAGES
import com.reprise.core.stats.StatsView
import com.reprise.core.stats.boardRows
import com.reprise.core.stats.formatRecordValue
import com.reprise.core.stats.unsyncedMessage
import com.reprise.core.units.WeightUnit
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsScreen(
    state: StatsView<List<PersonalRecordResponse>>,
    unsynced: Int,
    unit: WeightUnit,
    onRetry: () -> Unit,
    onOpenExercise: (String) -> Unit,
    onOpenBalance: () -> Unit,
    onOpenRecovery: () -> Unit,
    onOpenMeasurements: () -> Unit,
    onOpenDiary: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    belowTopBar: @Composable () -> Unit = {},
) {
    val records = (state as? StatsView.Ready)?.data.orEmpty()
    val rows = remember(records) { boardRows(records, NAME_ORDER) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Stats", Modifier.semantics { heading() }) })
        belowTopBar()
        LazyColumn(Modifier.weight(1f)) {
            item {
                AreaRow(
                    "Muscle balance",
                    "Hard sets per muscle, per week",
                    Icons.Rounded.AccessibilityNew,
                    onOpenBalance,
                )
                AreaRow("Recovery", "See which muscles are ready to train.", Icons.Rounded.Healing, onOpenRecovery)
                AreaRow("Body measurements", "Weight, body fat and tape", Icons.Rounded.Straighten, onOpenMeasurements)
                AreaRow("Symptom diary", "Pain and niggles · private", Icons.Rounded.Healing, onOpenDiary)
                HorizontalDivider(Modifier.padding(top = 8.dp))
                RecordsHeading()
            }
            if (unsynced > 0) {
                item { StatsNotice(Icons.Rounded.CloudUpload, unsyncedMessage(unsynced)) }
            }
            item { RecordsStatus(state, zone, onRetry) }
            itemsIndexed(rows, key = { _, row -> row.exerciseId }) { index, row ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                RecordRow(row, unit) { onOpenExercise(row.exerciseId) }
            }
        }
    }
}

@Composable
private fun AreaRow(
    title: String,
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatsIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            MutedText(description)
        }
        StatsIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight)
    }
}

@Composable
private fun RecordsHeading() {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Records",
            Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
        )
        MutedText("Newest first")
    }
}

@Composable
private fun RecordRow(
    row: BoardRow,
    unit: WeightUnit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.exerciseName, style = MaterialTheme.typography.titleMedium)
            MutedText(formatIsoDay(row.latestAchievedOn))
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            row.headline.forEach { record ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        RECORD_LABELS[record.recordType].orEmpty(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        formatRecordValue(record, unit),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
        StatsIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight)
    }
}

@Composable
private fun RecordsStatus(
    state: StatsView<List<PersonalRecordResponse>>,
    zone: ZoneId,
    onRetry: () -> Unit,
) {
    if (state is StatsView.Ready) {
        StatsStaleNotice(listOf(state), zone, onRetry)
        if (state.data.isEmpty()) {
            StatusCard(
                "No records yet — complete a session and your bests appear here.",
                Icons.Rounded.EmojiEvents,
            )
        }
    } else {
        StatsFallback(state, onRetry, connectionHint = "Muscle balance works offline.")
    }
}

@Composable
internal fun StatsFallback(
    state: StatsView<*>,
    onRetry: () -> Unit,
    connectionHint: String? = null,
) {
    when (state) {
        StatsView.Loading -> {
            StatusCard("Loading…") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }

        StatsView.NeedsConnection -> {
            StatusCard(STATS_MESSAGES.getValue("NEEDS_CONNECTION"), Icons.Rounded.CloudOff) {
                connectionHint?.let { MutedText(it) }
            }
        }

        StatsView.NotFound -> {
            StatusCard(STATS_MESSAGES.getValue("NOT_FOUND"))
        }

        is StatsView.Failed -> {
            StatusCard(state.message) {
                OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(STATS_MESSAGES.getValue("RETRY"))
                }
            }
        }

        is StatsView.Ready -> {
            return
        }
    }
}

@Composable
internal fun StatsStaleNotice(
    states: List<StatsView<*>>,
    zone: ZoneId,
    onRetry: () -> Unit,
) {
    val ready = states.filterIsInstance<StatsView.Ready<*>>()
    val since = ready.mapNotNull { it.staleSince }.minOrNull() ?: return
    val time = formatTime(since, zone)
    if (ready.any { it.refreshFailed }) {
        StatsNotice(Icons.Rounded.SyncProblem, "Couldn't refresh · as of $time", onRetry)
    } else {
        StatsNotice(Icons.Rounded.CloudOff, "Offline · as of $time")
    }
}

@Composable
internal fun StatusCard(
    message: String,
    icon: ImageVector? = null,
    content: @Composable () -> Unit = {},
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            icon?.let { StatsIcon(it, Modifier.size(32.dp)) }
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            content()
        }
    }
}

@Composable
internal fun StatsNotice(
    icon: ImageVector,
    message: String,
    onRetry: (() -> Unit)? = null,
) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatsIcon(icon, Modifier.size(20.dp))
            Text(
                message,
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(STATS_MESSAGES.getValue("RETRY"))
                }
            }
        }
    }
}

@Composable
internal fun StatsIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) = Icon(icon, contentDescription = null, modifier = modifier, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun MutedText(text: String) =
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
