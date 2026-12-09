package com.reprise.app.stats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.chartSummary
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LineChartTest {
    @get:Rule val compose = createComposeRule()
    private val points =
        listOf(ChartPoint("2026-11-15", 80.0), ChartPoint("2026-11-16", 90.0), ChartPoint("2026-11-17", 96.0))
    private val summary = chartSummary("Top set", points.map { it.value }, "kg", weightUnit = WeightUnit.LB)
    private val selection = mutableIntStateOf(0)
    private val ticks = mutableListOf<HapticFeedbackType>()
    private var scrollPosition: () -> Int = { error("Chart is not composed") }
    private val chart get() = compose.onNodeWithContentDescription(summary)

    private fun show() =
        compose.setContent {
            val scroll = rememberScrollState()
            scrollPosition = { scroll.value }
            CompositionLocalProvider(
                LocalHapticFeedback provides
                    object : HapticFeedback {
                        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                            ticks += hapticFeedbackType
                        }
                    },
            ) {
                Column(Modifier.verticalScroll(scroll)) {
                    Text("Selected ${selection.intValue}")
                    LineChart(
                        points,
                        "kg",
                        "Top set",
                        selection.intValue,
                        { selection.intValue = it },
                        weightUnit = WeightUnit.LB,
                    )
                    Box(Modifier.fillMaxWidth().height(1_200.dp))
                }
            }
        }

    @Test
    fun should_selectTheClosestPoint_when_tapped() {
        // Given
        show()

        // When
        chart.performTouchInput { click(Offset(width * 0.58f, centerY)) }

        // Then
        compose.onNodeWithText("Selected 1").assertExists()
        compose.runOnIdle { assertEquals(emptyList<HapticFeedbackType>(), ticks) }
    }

    @Test
    fun should_tickOncePerPointAndKeepThePageStill_when_draggingAcrossTheChart() {
        // Given
        show()

        // When
        chart.performTouchInput {
            down(Offset(width * 0.15f, centerY))
            moveTo(Offset(width * 0.28f, centerY))
            moveTo(Offset(width * 0.57f, centerY))
            moveTo(Offset(width * 0.65f, centerY))
            moveTo(Offset(width * 0.95f, centerY - height * 0.25f))
            up()
        }

        // Then
        compose.onNodeWithText("Selected 2").assertExists()
        compose.runOnIdle {
            assertEquals(0, scrollPosition())
            assertEquals(List(2) { HapticFeedbackType.TextHandleMove }, ticks)
        }
    }

    @Test
    fun should_describeTheSeriesAndMoveOnePoint_when_talkBackActionsAreUsed() {
        // Given
        selection.intValue = 1
        show()
        chart.assertExists()

        // When / Then
        action("Next point")
        compose.onNodeWithText("Selected 2").assertExists()
        action("Previous point")
        compose.onNodeWithText("Selected 1").assertExists()
        chart.assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "16 Nov 2026 selected, 198.4 lb"),
        )
    }

    private fun action(label: String) {
        val actions = chart.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.single { it.label == label }.action()) }
    }
}
