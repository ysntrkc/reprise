package com.reprise.app.session.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reprise.app.ui.Overline
import com.reprise.core.session.RestTimer
import com.reprise.core.session.remainingMs
import com.reprise.core.stats.formatClock
import kotlin.math.ceil

/** Whole seconds left, rounded up as the PWA's `useRestTimer` does. */
fun restLeft(
    timer: RestTimer,
    nowMs: Long,
): Int = ceil(remainingMs(timer, nowMs) / 1000.0).toInt()

/** "1 minute 47 seconds", "45 seconds", "2 minutes". */
fun spokenDuration(seconds: Int): String {
    val minutes = seconds / 60
    val rest = seconds % 60

    fun part(
        n: Int,
        word: String,
    ) = "$n $word" + if (n == 1) "" else "s"
    return listOfNotNull(
        part(minutes, "minute").takeIf { minutes > 0 },
        part(rest, "second").takeIf { rest > 0 || minutes == 0 },
    ).joinToString(" ")
}

private fun clock(seconds: Int) = formatClock(seconds.toDouble())

/** The rest's own state, read once per tick from the stored instant. */
private class RestView(
    timer: RestTimer,
    nowMs: Long,
) {
    val left = restLeft(timer, nowMs)
    val total = ceil(timer.totalMs / 1000.0).toInt()
    val ended = left == 0
    val paused = timer.remainingMs != null
    val fraction = if (total > 0) (left.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/**
 * One vibration when the rest reaches 0:00 on screen, and none for a rest that was already over when
 * the screen was built (the PWA's `notified`).
 */
@Composable
private fun BuzzAtEnd(
    timer: RestTimer,
    ended: Boolean,
    vibrate: () -> Unit,
) {
    var armed by remember(timer.endsAt) { mutableStateOf(!ended) }
    LaunchedEffect(ended, armed) {
        if (ended && armed) {
            armed = false
            vibrate()
        }
    }
}

@Composable
private fun RestProgress(fraction: Float) =
    LinearProgressIndicator(
        progress = { fraction },
        drawStopIndicator = {},
        modifier = Modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = "Rest remaining" },
    )

/** Frame 11: the rest in place of the primary, in Focus and List alike. */
@Composable
fun RestBar(
    timer: RestTimer,
    nowMs: Long,
    next: String?,
    onOpen: () -> Unit,
    onAdjust: (Int) -> Unit,
    onStop: () -> Unit,
) {
    val rest = RestView(timer, nowMs)
    val haptics = LocalHapticFeedback.current
    // The system's touch-feedback setting governs this, as it does the confirm on logging (spec §5.4).
    BuzzAtEnd(timer, rest.ended) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    val colors = MaterialTheme.colorScheme
    val state =
        if (rest.ended) {
            "Rest is over"
        } else if (rest.paused) {
            "Paused"
        } else {
            "Rest"
        }
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth()) {
            RestProgress(rest.fraction)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(role = Role.Button, onClick = onOpen)
                            .semantics(mergeDescendants = true) {
                                contentDescription = "Rest ${spokenDuration(rest.left)} left, open rest screen"
                            },
                ) {
                    Text(
                        clock(rest.left),
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (rest.ended) colors.primary else colors.onSurface,
                    )
                    Text(
                        state + next?.let { " · next $it" }.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!rest.ended) {
                        OutlinedButton(
                            onClick = { onAdjust(-30) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text("−30 s") }
                    }
                    OutlinedButton(
                        onClick = { onAdjust(30) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("+30 s") }
                    FilledTonalButton(onClick = onStop, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(if (rest.ended) "Done" else "Skip")
                    }
                }
            }
        }
    }
}

/** Frame 12: the whole screen for the rest; Hide keeps it running behind the bar. */
@Composable
fun RestScreen(
    timer: RestTimer,
    nowMs: Long,
    nextSet: String?,
    nextLoad: String?,
    setNumber: Int?,
    onAdjust: (Int) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onHide: () -> Unit,
) {
    BackHandler(onBack = onHide)
    val rest = RestView(timer, nowMs)
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp)) {
            TextButton(onClick = onHide, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, null)
                Text("Hide", modifier = Modifier.padding(start = 6.dp))
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Overline(if (rest.paused) "Paused" else "Rest")
                Text(
                    clock(rest.left),
                    fontSize = 120.sp,
                    fontWeight = FontWeight.Bold,
                    color =
                        when {
                            rest.ended -> colors.primary
                            rest.paused -> colors.onSurfaceVariant
                            else -> colors.onSurface
                        },
                    modifier =
                        Modifier.semantics {
                            contentDescription = "${spokenDuration(rest.left)} left"
                            liveRegion = LiveRegionMode.Polite
                        },
                )
                Text("of ${clock(rest.total)}", style = MaterialTheme.typography.bodyLarge)
                RestProgress(rest.fraction)
                Spacer(Modifier.height(12.dp))
                if (rest.ended) {
                    Text(
                        "Rest is over" + nextSet?.let { " · next $it" }.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                    )
                } else {
                    nextSet?.let { Text("Next: $it", style = MaterialTheme.typography.titleMedium) }
                }
                nextLoad?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                if (!rest.ended) {
                    OutlinedButton(
                        onClick = { onAdjust(-30) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text("−30 s") }
                    FilledTonalButton(
                        onClick = if (rest.paused) onResume else onPause,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Icon(
                            if (rest.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(if (rest.paused) "Resume" else "Pause", modifier = Modifier.padding(start = 6.dp))
                    }
                }
                OutlinedButton(
                    onClick = { onAdjust(30) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("+30 s") }
            }
            Button(
                onClick = {
                    onStop()
                    onHide()
                },
                shape = RoundedCornerShape(32.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
            ) {
                Text(
                    when {
                        rest.ended -> "Done"
                        setNumber == null -> "End rest"
                        else -> "Start set $setNumber"
                    },
                    fontSize = 18.sp,
                )
            }
        }
    }
}
