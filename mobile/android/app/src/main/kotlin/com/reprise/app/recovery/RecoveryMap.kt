package com.reprise.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.reprise.app.stats.MutedText
import com.reprise.core.balance.muscleLabel
import com.reprise.core.recovery.MuscleRecovery
import com.reprise.core.recovery.MuscleState

private val minimumTarget = 48.dp

@Composable
internal fun RecoveryMap(
    muscles: List<MuscleRecovery>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val states = remember(muscles) { muscles.associate { it.muscle to it.state } }
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.widthIn(max = 320.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BodyView("Front", frontRegions, frontGuide, states, selected, onSelect, Modifier.weight(1f))
                BodyView("Back", backRegions, backGuide, states, selected, onSelect, Modifier.weight(1f))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                MuscleState.entries.forEach { RecoveryStatus(it) }
            }
            Text(
                "${muscleLabel(selected)} · ${states.getValue(selected).label}",
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun BodyView(
    side: String,
    regions: List<BodyRegion>,
    guide: Path,
    states: Map<String, MuscleState>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val select by rememberUpdatedState(onSelect)
    var focused by remember { mutableStateOf<String?>(null) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(BODY_WIDTH / BODY_HEIGHT)) {
            val scale = maxWidth / BODY_WIDTH
            regions.forEach { region ->
                val pad = region.pad(minimumTarget / scale)
                val muscle = region.muscle
                Box(
                    Modifier
                        .absoluteOffset(scale * pad.left, scale * pad.top)
                        .size(minimumTarget)
                        .onFocusChanged { focused = if (it.isFocused) muscle else focused?.takeUnless { it == muscle } }
                        .selectable(selected = selected == muscle, role = Role.Button, onClick = { select(muscle) })
                        .semantics {
                            contentDescription = "${muscleLabel(muscle)}, $side"
                            stateDescription = states.getValue(muscle).label
                        },
                )
            }
            // Pointer input goes to the one canvas above the overlapping semantics targets.
            Canvas(
                Modifier
                    .matchParentSize()
                    .testTag("recovery-map-$side")
                    .pointerInput(regions) {
                        detectTapGestures { point ->
                            val factor = size.width.toFloat() / BODY_WIDTH
                            regions.muscleAt(point / factor, minimumTarget.toPx() / factor)?.let(select)
                        }
                    },
            ) {
                val factor = size.width / BODY_WIDTH
                scale(factor, factor, pivot = Offset.Zero) {
                    drawPath(silhouette, colors.surfaceContainerHighest)
                    drawPath(silhouette, colors.outline, style = Stroke(1f))
                    drawRegions(regions, states, colors, selected, focused)
                    scale(-1f, 1f, pivot = Offset(BODY_WIDTH / 2, 0f)) {
                        drawRegions(regions, states, colors, selected, focused)
                    }
                    drawPath(guide, colors.outline, style = Stroke(1f))
                }
            }
        }
        MutedText(side)
    }
}

private fun DrawScope.drawRegions(
    regions: List<BodyRegion>,
    states: Map<String, MuscleState>,
    colors: ColorScheme,
    selected: String,
    focused: String?,
) {
    for (region in regions) {
        val state = states.getValue(region.muscle)
        drawPath(region.path, colors.recoveryFill(state))
        clipPath(region.path) { drawRecoveryTexture(state, colors, region.bounds, step = 5f) }
        drawPath(region.path, colors.surface, style = Stroke(1f))
    }
    for (region in regions) {
        if (region.muscle == selected) drawPath(region.path, colors.primary, style = Stroke(2f))
        if (region.muscle == focused) drawPath(region.path, colors.onSurface, style = Stroke(2f))
    }
}
