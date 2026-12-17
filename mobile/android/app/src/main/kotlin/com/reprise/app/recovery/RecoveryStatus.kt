package com.reprise.app.recovery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import com.reprise.app.stats.MutedText
import com.reprise.core.recovery.MuscleState

internal val MuscleState.label: String
    get() =
        when (this) {
            MuscleState.RECOVERED -> "Recovered"
            MuscleState.RECOVERING -> "Recovering"
            MuscleState.FATIGUED -> "Fatigued"
        }

@Composable
internal fun RecoveryStatus(state: MuscleState) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(12.dp)) {
            val bounds = Rect(Offset.Zero, size)
            drawRect(colors.recoveryFill(state))
            clipRect { drawRecoveryTexture(state, colors, bounds, 4.dp.toPx()) }
            drawRect(colors.outline, style = Stroke(1.dp.toPx()))
        }
        MutedText(state.label)
    }
}

internal fun ColorScheme.recoveryFill(state: MuscleState) =
    when (state) {
        MuscleState.RECOVERED -> outline
        MuscleState.RECOVERING -> surfaceContainerHighest
        MuscleState.FATIGUED -> onSurfaceVariant
    }

/** Shared texture for the map and its swatches. Recovered is solid, recovering striped, fatigued dotted. */
internal fun DrawScope.drawRecoveryTexture(
    state: MuscleState,
    colors: ColorScheme,
    bounds: Rect,
    step: Float,
) {
    when (state) {
        MuscleState.RECOVERED -> {
            return // The fill is the solid swatch.
        }

        MuscleState.RECOVERING -> {
            var x = bounds.left - bounds.height
            while (x < bounds.right) {
                drawLine(colors.outline, Offset(x, bounds.bottom), Offset(x + bounds.height, bounds.top), step / 5)
                x += step
            }
        }

        MuscleState.FATIGUED -> {
            var x = bounds.left + step / 2
            while (x < bounds.right) {
                var y = bounds.top + step / 2
                while (y < bounds.bottom) {
                    drawCircle(colors.surface, radius = step / 5, center = Offset(x, y))
                    y += step
                }
                x += step
            }
        }
    }
}
