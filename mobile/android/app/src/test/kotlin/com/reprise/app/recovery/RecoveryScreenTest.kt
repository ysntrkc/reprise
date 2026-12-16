package com.reprise.app.recovery

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.reprise.core.balance.CANONICAL_MUSCLES
import com.reprise.core.balance.muscleLabel
import com.reprise.core.recovery.MuscleState
import com.reprise.core.recovery.computeRecovery
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecoveryScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun show() {
        val empty = computeRecovery(emptyList(), emptyMap(), Instant.EPOCH)
        val recovery =
            empty.copy(
                muscles =
                    empty.muscles.map { row ->
                        when (row.muscle) {
                            "chest" -> {
                                row.copy(state = MuscleState.RECOVERING, hoursSinceLastTrained = 12.6)
                            }

                            "triceps" -> {
                                row.copy(
                                    state = MuscleState.FATIGUED,
                                    hoursSinceLastTrained = 1.0,
                                    hardSets7d = 9.0,
                                    volumeKg7d = 1500.0,
                                )
                            }

                            else -> {
                                row
                            }
                        }
                    },
            )
        compose.setContent { RecoveryScreen(recovery, onBack = {}) }
    }

    @Test
    fun should_revealAndSelectTheMatchingRow_when_aMapRegionIsActivatedThroughSemantics() {
        // Given
        show()
        compose.onNodeWithText("Chest · Recovering").assertExists()
        CANONICAL_MUSCLES.forEach { compose.onNodeWithText(muscleLabel(it)).assertExists() }
        val region = compose.onNodeWithContentDescription("Triceps, Back")

        // When
        region
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Fatigued"))
            .performSemanticsAction(SemanticsActions.OnClick)

        // Then
        compose
            .onNode(
                hasText("Triceps") and hasText("Fatigued") and hasText("Last trained 1 h ago") and hasText("1.5 t")
                    and hasText("9 hard sets"),
            ).assertIsSelected()
            .assertIsDisplayed()
        compose.onNodeWithText("Chest").assertIsNotSelected()
    }

    @Test
    fun should_selectThePaintedRegion_when_tappingTheMirroredArm() {
        // Given
        show()
        val map = compose.onNodeWithTag("recovery-map-Back").performScrollTo()

        // When: right triceps, inside the larger shoulder pad as well.
        map.performTouchInput { click(Offset(width * 114f / 144f, height * 92f / 264f)) }

        // Then
        compose.onNodeWithText("Triceps").assertIsSelected().assertIsDisplayed()
    }
}
