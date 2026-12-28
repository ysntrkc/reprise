package com.reprise.app.recovery

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.reprise.core.recovery.StrengthAfterBreak
import com.reprise.core.units.WeightUnit
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StrengthAfterBreakCardTest {
    @get:Rule val compose = createComposeRule()

    private val range = StrengthAfterBreak.Range(28, "2026-11-20", 126.0, "2026-11-13", 90, 100, 113.4, 126.0)

    private fun show(
        estimate: StrengthAfterBreak,
        unit: WeightUnit = WeightUnit.KG,
    ) = compose.setContent { Column { StrengthAfterBreakCard(estimate, unit) } }

    @Test
    fun should_showTheLikelyRangeAndItsSource_when_theBreakIsInABand() {
        // Given / When
        show(range)

        // Then
        compose.onNodeWithText("AFTER TIME OFF").assertExists()
        compose.onNodeWithText("Last trained 20 Nov 2026 · 28 days ago").assertExists()
        compose.onNodeWithText("LIKELY E1RM TODAY").assertExists()
        compose.onNode(hasText("113.5–126 kg")).assertExists()
        compose.onNodeWithText("90–100 % of your recent best, 126 kg on 13 Nov 2026").assertExists()
        compose.onNodeWithText("Strength usually holds for about three weeks, then eases off.").assertExists()
        compose.onNodeWithText("This doesn't change your suggested weights.").assertExists()
    }

    @Test
    fun should_convertBothEnds_when_theUnitIsPounds() {
        // Given / When
        show(range, WeightUnit.LB)

        // Then
        compose.onNode(hasText("250–278 lb")).assertExists()
        compose.onNodeWithText("90–100 % of your recent best, 278 lb on 13 Nov 2026").assertExists()
    }

    @Test
    fun should_giveAdviceWithoutANumber_when_theBreakIsLong() {
        // Given / When
        show(StrengthAfterBreak.LongBreak(199, "2026-06-02"))

        // Then
        compose.onNodeWithText("Last trained 2 Jun 2026 · 199 days ago").assertExists()
        compose.onNodeWithText("Long break").assertExists()
        compose
            .onNodeWithText(
                "After more than six months there is no reliable estimate. Start light, build up over a few " +
                    "sessions, then test a heavy set again.",
            ).assertExists()
        compose.onNodeWithText("LIKELY E1RM TODAY").assertDoesNotExist()
        compose.onNodeWithText("This doesn't change your suggested weights.").assertExists()
    }

    @Test
    fun should_renderNothing_when_thereIsNoClaim() {
        // Given / When
        show(StrengthAfterBreak.None)

        // Then
        compose.onNodeWithText("AFTER TIME OFF").assertDoesNotExist()
    }
}
