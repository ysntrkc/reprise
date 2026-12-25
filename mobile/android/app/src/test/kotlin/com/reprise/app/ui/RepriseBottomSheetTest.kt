package com.reprise.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

private const val STATUS_BAR = 120
private const val NAVIGATION_BAR = 60

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class RepriseBottomSheetTest {
    @get:Rule val compose = createComposeRule()

    /** Opens a sheet under real system bars; Robolectric reports none, so the test sends them. */
    private fun open(content: Dp) {
        compose.setContent {
            RepriseBottomSheet(onDismissRequest = {}) {
                Box(Modifier.testTag("content").verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth().height(content))
                }
            }
        }
        compose.runOnIdle {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, STATUS_BAR, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(ShadowDialog.getLatestDialog().window!!.decorView, insets)
        }
        compose.waitForIdle()
    }

    private fun top() =
        compose
            .onNodeWithTag("content")
            .fetchSemanticsNode()
            .positionOnScreen.y

    private fun flingUp() {
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("content").performTouchInput {
            swipe(Offset(centerX, 1500f), Offset(centerX, 300f), durationMillis = 80)
        }
    }

    @Test
    fun should_comeToRest_when_aSheetAlmostAsTallAsTheScreenIsFlungUp() {
        // Given: at rest the sheet ends just below the status bar, so the fling carries it under the bar.
        open(800.dp)
        val rest = top()

        // When: the clock is driven by hand, because a sheet that never settles would never be idle.
        flingUp()
        compose.mainClock.advanceTimeBy(3_000)

        // Then
        val positions =
            (1..30).map {
                compose.mainClock.advanceTimeBy(32)
                top()
            }
        assertEquals(List(30) { rest }, positions)
    }

    @Test
    fun should_stayBelowTheStatusBar_when_theContentIsTallerThanTheScreen() {
        // When
        open(2_000.dp)

        // Then: the sheet itself starts under the bar, so its drag handle does too.
        val sheet = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Bottom Sheet"))
        assertEquals(STATUS_BAR.toFloat(), sheet.fetchSemanticsNode().positionOnScreen.y)
    }
}
