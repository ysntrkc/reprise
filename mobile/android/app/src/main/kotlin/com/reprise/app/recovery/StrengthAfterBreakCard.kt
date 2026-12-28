package com.reprise.app.recovery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.core.formatIsoDay
import com.reprise.core.recovery.StrengthAfterBreak
import com.reprise.core.stats.formatEstimate
import com.reprise.core.stats.formatEstimateRange
import com.reprise.core.units.WeightUnit

/** F-23: how much of this exercise's recent strength is likely left. Renders nothing under three weeks. */
@Composable
internal fun StrengthAfterBreakCard(
    estimate: StrengthAfterBreak,
    unit: WeightUnit,
    modifier: Modifier = Modifier,
) {
    val (daysOff, lastTrained) =
        when (estimate) {
            StrengthAfterBreak.None -> return
            is StrengthAfterBreak.Range -> estimate.daysOff to estimate.lastTrained
            is StrengthAfterBreak.LongBreak -> estimate.daysOff to estimate.lastTrained
        }
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.History,
                    contentDescription = null,
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Overline("After time off", Modifier.semantics { heading() })
            }
            Text(
                "Last trained ${formatIsoDay(lastTrained)} · $daysOff days ago",
                style = MaterialTheme.typography.titleMedium,
            )
            when (estimate) {
                is StrengthAfterBreak.Range -> LikelyRange(estimate, unit)
                else -> LongBreakAdvice()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Info,
                    contentDescription = null,
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "This doesn't change your suggested weights.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun LikelyRange(
    estimate: StrengthAfterBreak.Range,
    unit: WeightUnit,
) {
    Overline("Likely e1RM today", Modifier.padding(top = 8.dp))
    val figure = formatEstimateRange(estimate.lowKg, estimate.highKg, unit)
    Text(
        buildAnnotatedString {
            append(figure.substringBeforeLast(' '))
            // The unit is part of the text so it is read aloud, just set smaller like the chart headline.
            withStyle(SpanStyle(fontSize = MaterialTheme.typography.titleMedium.fontSize)) {
                append(' ')
                append(unit.label)
            }
        },
        style = MaterialTheme.typography.displaySmall,
        fontWeight = FontWeight.SemiBold,
    )
    Text(
        "${estimate.lowPercent}–${estimate.highPercent} % of your recent best, " +
            "${formatEstimate(estimate.recentBestKg, unit)} on ${formatIsoDay(estimate.recentBestOn)}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        "Strength usually holds for about three weeks, then eases off.",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
}

@Composable
private fun LongBreakAdvice() {
    Text("Long break", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
    Text(
        "After more than six months there is no reliable estimate. Start light, build up over a few sessions, " +
            "then test a heavy set again.",
        Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodyLarge,
    )
}
