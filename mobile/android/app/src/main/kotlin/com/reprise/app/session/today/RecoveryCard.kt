package com.reprise.app.session.today

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.reprise.app.stats.MutedText
import com.reprise.app.ui.Overline
import com.reprise.core.balance.muscleLabel
import com.reprise.core.recovery.MuscleState
import com.reprise.core.recovery.Recovery

@Composable
internal fun RecoveryCard(
    recovery: Recovery,
    onOpenMap: () -> Unit,
) {
    val (muscles, suggestions) = recovery
    val recovered =
        (
            suggestions +
                muscles
                    .filter {
                        it.state == MuscleState.RECOVERED
                    }.map { it.muscle }
        ).distinct().take(4)
    val neglected = suggestions.filter { name -> muscles.any { it.muscle == name && it.notTrainedLately } }
    val recovering = muscles.filter { it.state != MuscleState.RECOVERED }
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Recovery", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            RecoveredChips(recovered)
            HorizontalDivider()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append("Train today: ") }
                        append(
                            suggestions
                                .joinToString(
                                    transform = ::muscleLabel,
                                ).ifEmpty { "No recovered muscles to suggest" },
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (neglected.isNotEmpty()) {
                    MutedText(
                        "${neglected.joinToString(transform = ::muscleLabel)}: not trained lately",
                    )
                }
            }
            if (recovering.isNotEmpty()) {
                val names = recovering.take(2).joinToString { muscleLabel(it.muscle) }
                val extra = if (recovering.size > 2) " +${recovering.size - 2} more" else ""
                MutedText("Still recovering: $names$extra")
            }
            FilledTonalButton(onClick = onOpenMap, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Recovery map")
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
    }
}

@Composable
private fun RecoveredChips(recovered: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Overline("Recovered")
        if (recovered.isEmpty()) {
            MutedText("None yet")
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                recovered.forEach { muscle ->
                    Text(
                        muscleLabel(muscle),
                        Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}
