package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalTestApi::class)
class MeasurementJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "measurement")

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_refreshTheListAndWeightTrend_when_aMeasurementIsAddedAndEdited() {
        rig.withFixtures(compose, "/body-measurements") {
            // Given: an earlier weight so today's measurement can form a trend.
            rig.seedWeight(LocalDate.now().minusDays(1).toString(), 80.0)
            rig.signIn(compose)
            rig.openTab(compose, "Stats")
            compose.awaitText("Body measurements").performClick()
            compose.awaitText("Add another value to see a trend.")

            // When: today's weight and waist are saved.
            compose.awaitText("Add").performClick()
            compose.awaitText("Add measurement")
            enter("Weight (kg)", "82")
            enter("Waist (cm)", "85")
            save("Add measurement")

            // Then: both values are in the list and the new weight is on the chart.
            val added = "Weight 82 kg · Waist 85 cm"
            assertTrend("Weight over 2 measurements, from 80 kg to 82 kg")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText(added))
            compose.awaitText(added).assertIsDisplayed().performClick()

            // When: only the weight is edited.
            compose.awaitText("Edit measurement")
            enter("Weight (kg)", "81")
            save("Edit measurement")

            // Then: the new weight replaces the old value in the chart and list.
            list.performScrollToIndex(0)
            assertTrend("Weight over 2 measurements, from 80 kg to 81 kg")
            val edited = "Weight 81 kg · Waist 85 cm"
            list.performScrollToNode(hasText(edited))
            compose.awaitText(edited).assertIsDisplayed()
            compose.onNode(hasText(added)).assertDoesNotExist()
        }
    }

    private fun enter(
        label: String,
        value: String,
    ) {
        val field = hasSetTextAction() and hasText(label)
        compose.waitUntilAtLeastOneExists(field, JOURNEY_TIMEOUT)
        compose.onNode(field).performScrollTo().performTextReplacement(value)
    }

    private fun save(title: String) {
        compose.awaitText("Save measurement").performClick()
        compose.waitUntilDoesNotExist(hasText(title), JOURNEY_TIMEOUT)
    }

    private fun assertTrend(description: String) {
        val chart = hasContentDescription(description)
        compose.waitUntilAtLeastOneExists(chart, JOURNEY_TIMEOUT)
        compose.onNode(chart).performScrollTo().assertIsDisplayed()
    }
}
