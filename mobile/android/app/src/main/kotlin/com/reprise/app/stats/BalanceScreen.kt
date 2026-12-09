package com.reprise.app.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reprise.core.balance.Balance
import com.reprise.core.balance.BalanceWindow
import com.reprise.core.balance.CANONICAL_MUSCLES
import com.reprise.core.balance.muscleLabel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SYNC_TIME = DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BalanceScreen(
    state: BalanceState,
    onWindow: (BalanceWindow) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Muscle balance", Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Stats")
                }
            },
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                BalanceState.Loading -> {
                    StatusCard("Loading balance")
                }

                is BalanceState.Ready -> {
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BalanceWindowControl(state.window, onWindow)
                        val weekly = state.window == BalanceWindow.SEVEN_DAYS
                        MutedText(if (weekly) "Sets per week" else "Four-week average, sets per week")
                    }
                    if (state.balance.sessionsCounted == 0) {
                        StatusCard("No completed sessions in this window", Icons.Rounded.EventBusy)
                    } else {
                        BalanceDetails(state.balance)
                    }
                    BalanceSyncTime(state.lastPulledAt)
                }
            }
        }
    }
}

@Composable
private fun BalanceWindowControl(
    window: BalanceWindow,
    onWindow: (BalanceWindow) -> Unit,
) {
    val windows = BalanceWindow.entries
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().semantics { contentDescription = "Window" }) {
        windows.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == window,
                onClick = { onWindow(option) },
                shape = SegmentedButtonDefaults.itemShape(index, windows.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("${option.days} days")
            }
        }
    }
}

@Composable
private fun BalanceDetails(balance: Balance) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val top = balance.ranked.firstOrNull()?.setsPerWeek ?: 0.0
        Column {
            balance.ranked.forEachIndexed { index, row ->
                BalanceBar(
                    muscleLabel(row.muscle),
                    perWeek(row.setsPerWeek),
                    (row.setsPerWeek / top).toFloat(),
                    index == 0,
                )
            }
        }
        if (balance.notTrained.isNotEmpty()) {
            NotTrained(balance.notTrained)
        }
        if (balance.unattributedSetsPerWeek > 0) {
            MutedText("${perWeek(balance.unattributedSetsPerWeek)} sets per week not attributed to a muscle")
        }
    }
}

@Composable
private fun BalanceBar(
    muscle: String,
    value: String,
    fraction: Float,
    isTop: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 36.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(muscle, Modifier.width(104.dp), fontSize = 15.sp, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f).height(12.dp).background(colors.surfaceContainerHigh, CircleShape)) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(12.dp)
                    .background(if (isTop) colors.primary else colors.onSurfaceVariant, CircleShape),
            )
        }
        Text(
            value,
            Modifier.widthIn(min = 44.dp),
            style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun NotTrained(muscles: List<String>) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "Not trained",
                Modifier.semantics { heading() },
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
            MutedText("${muscles.size} of ${CANONICAL_MUSCLES.size}")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            muscles.forEach { muscle ->
                Text(
                    muscleLabel(muscle),
                    Modifier
                        .drawWithCache {
                            val width = 1.dp.toPx()
                            val stroke =
                                Stroke(
                                    width,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                                )
                            onDrawBehind {
                                drawRoundRect(
                                    colors.outline,
                                    topLeft = Offset(width / 2, width / 2),
                                    size = Size(size.width - width, size.height - width),
                                    cornerRadius = CornerRadius(8.dp.toPx()),
                                    style = stroke,
                                )
                            }
                        }.padding(horizontal = 12.dp, vertical = 6.dp),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun BalanceSyncTime(lastPulledAt: String?) {
    val synced = lastPulledAt?.let { SYNC_TIME.format(Instant.parse(it).atZone(ZoneId.systemDefault())) }
    Row(
        Modifier.padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatsIcon(Icons.Rounded.PhoneAndroid, Modifier.size(16.dp))
        MutedText("From this phone's data, " + if (synced == null) "not yet synced" else "last synced $synced")
    }
}

private fun perWeek(value: Double) = String.format(Locale.ROOT, "%.1f", value)
