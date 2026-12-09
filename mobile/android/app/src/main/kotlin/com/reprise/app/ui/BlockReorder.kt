package com.reprise.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex

internal const val DROP_LINE = "drop-line"

internal fun insertionAt(
    y: Float,
    count: Int,
    bounds: Map<Int, Rect>,
): Int = (0 until count).firstOrNull { index -> bounds[index]?.let { y < it.center.y } == true } ?: count

internal fun dropTarget(
    from: Int,
    insertion: Int,
): Int = if (insertion > from) insertion - 1 else insertion

internal class BlockReorder(
    val count: Int,
) {
    internal val bounds = mutableMapOf<Int, Rect>()
    var lifted by mutableStateOf<Int?>(null)
        private set
    private var insertion by mutableStateOf<Int?>(null)
    internal var offsetY by mutableStateOf(0f)
        private set

    fun lift(index: Int): Boolean {
        if (lifted != null) return false
        lifted = index
        insertion = index
        return true
    }

    fun destination(index: Int): Int = insertion?.let { dropTarget(index, it) } ?: index

    fun move(
        y: Float,
        startY: Float,
    ) {
        val top = bounds[0]?.top ?: y
        val bottom = bounds[count - 1]?.bottom ?: y
        offsetY = y.coerceIn(minOf(top, bottom), maxOf(top, bottom)) - startY
        insertion = insertionAt(y, count, bounds)
    }

    fun reset() {
        lifted = null
        insertion = null
        offsetY = 0f
    }

    @Composable
    fun DropLine(index: Int) {
        if (insertion == index) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                    .testTag(DROP_LINE)
                    .zIndex(2f),
            )
        }
    }
}

/** A body yields to clicks and scrolling until held. A handle owns the pointer from down. */
@Composable
internal fun Modifier.reorderGesture(
    reorder: BlockReorder,
    index: Int,
    onMove: (Int, Int) -> Unit,
    hold: Boolean = true,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val moveBlock by rememberUpdatedState(onMove)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { coordinates = it }
        .pointerInput(reorder, index, hold, haptic) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = !hold)
                val start = if (hold) awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture else down
                val layout = coordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
                val startY = layout.localToRoot(start.position).y
                if (!reorder.lift(index)) return@awaitEachGesture
                if (!hold) down.consume()
                if (hold) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                try {
                    while (true) {
                        // Consume the release before any child click can run.
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == start.id } ?: break
                        if (change.isConsumed) break
                        change.consume()
                        if (!change.pressed) {
                            val to = reorder.destination(index)
                            if (to != index) moveBlock(index, to)
                            break
                        }
                        if (layout.isAttached && change.position != change.previousPosition) {
                            reorder.move(layout.localToRoot(change.position).y, startY)
                        }
                    }
                } finally {
                    reorder.reset()
                }
            }
        }
}

/** Moves the lifted block with the finger. */
internal fun Modifier.liftedLayer(
    reorder: BlockReorder,
    index: Int,
): Modifier =
    graphicsLayer {
        translationY = if (reorder.lifted == index) reorder.offsetY else 0f
    }

/** Records each block's bounds for the drop calculation; the lifted block draws on top. */
internal fun Modifier.reorderBounds(
    reorder: BlockReorder,
    index: Int,
): Modifier =
    zIndex(if (reorder.lifted == index) 1f else 0f).onGloballyPositioned {
        reorder.bounds[index] = Rect(it.positionInRoot(), it.size.toSize())
    }
