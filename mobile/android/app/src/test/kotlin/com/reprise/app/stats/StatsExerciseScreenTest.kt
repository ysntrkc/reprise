package com.reprise.app.stats

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.awaitText
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.PersonalRecordResponse.RecordType
import com.reprise.core.api.model.ProducingSet
import com.reprise.core.api.model.ProgressionPoint
import com.reprise.core.api.model.ProgressionResponse
import com.reprise.core.api.model.ProgressionResponse.Metric
import com.reprise.core.api.model.Trend
import com.reprise.core.recovery.StrengthAfterBreak
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.StatsView
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class StatsExerciseScreenTest {
    @get:Rule val compose = createComposeRule()
    private val longest =
        PersonalRecordResponse("plank", "Plank", RecordType.MAX_DURATION, 105.0, "s", "2026-11-03", "session")
    private val empty = ProgressionResponse("plank", "Plank", Metric.DURATION, "s", emptyList())
    private var destination: String? = null

    private fun show(
        state: StatsExerciseState,
        unsynced: Int = 0,
        afterBreak: StrengthAfterBreak = StrengthAfterBreak.None,
    ) = compose.setContent {
        StatsExerciseScreen(
            state = state,
            unsynced = unsynced,
            afterBreak = afterBreak,
            unit = WeightUnit.KG,
            onBack = {},
            onRetry = {},
            onRange = {},
            onMetric = {},
            onSelect = {},
            onOpenSession = { destination = it },
            zone = ZoneId.of("UTC"),
        )
    }

    @Test
    fun should_showTheAppliedChipAndRecords_when_oneMetricHasAnEmptyRange() {
        // Given / When
        val record = longest.copy(producingSet = ProducingSet(durationSeconds = 105))
        show(
            StatsExerciseState(
                range = StatsRange.Custom("2026-09-01", "2026-09-30"),
                records = ready(listOf(record)),
                progression = ready(empty),
            ),
        )

        // Then
        compose.awaitText("No sessions in this range.")
        compose.onNodeWithText("1 Sep – 30 Sep 2026").assertIsSelected()
        compose.awaitText("Records")
        compose.onNodeWithText("Time").assertDoesNotExist()
        compose.onNodeWithText("Sessions").assertDoesNotExist()
        compose.onNode(hasText("Longest") and hasText("3 Nov 2026 · 1:45") and hasText("1:45")).performClick()
        compose.runOnIdle { assertEquals("session", destination) }

        // When / Then: the applied chip reopens the picker with both dates selected.
        compose.onNodeWithText("1 Sep – 30 Sep 2026").performClick()
        compose.awaitText("1 Sep – 30 Sep")
        compose.onNodeWithText("Apply").assertIsEnabled()
    }

    @Test
    fun should_showCardioMetricsAndFormattedHero_when_bothCardioRecordsExist() {
        // Given / When
        val cardio = longest.copy(exerciseName = "Treadmill running", value = 1930.0)
        val point = ProgressionPoint("2026-11-18", 1930.0, "session", 3.4)
        val series = empty.copy(points = listOf(point), trend = Trend(totalChange = 250.0, totalChangePercent = 14.9))
        show(
            StatsExerciseState(
                records = ready(listOf(cardio, cardio.copy(recordType = RecordType.MAX_DISTANCE, unit = "km"))),
                progression = ready(series),
            ),
        )

        // Then
        compose.awaitText("18 Nov 2026 · +3.4 %")
        compose.onNodeWithText("Treadmill running").assertExists()
        compose.onNode(hasText("Time") and hasClickAction()).assertIsSelected()
        compose.onNodeWithText("Distance").assertExists()
        compose.onNodeWithText("+4:10 (+14.9 %) over range").assertExists()
        compose
            .onNode(
                hasText("32:10") and
                    hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)),
            ).assertExists()
    }

    @Test
    fun should_showTheRoundedEstimateAndOrderedRecords_when_strengthMetricsExist() {
        // Given / When
        val weight =
            longest.copy(
                exerciseName = "Bench press",
                recordType = RecordType.MAX_WEIGHT,
                value = 90.0,
                unit = "kg",
            )
        val estimate = weight.copy(recordType = RecordType.EST_1_RM, value = 95.8)
        val point = ProgressionPoint("2026-11-17", 95.8, "session", 1.1)
        val series = empty.copy(metric = Metric.EST_ONE_REP_MAX, unit = "kg", points = listOf(point))
        show(StatsExerciseState(records = ready(listOf(weight, estimate)), progression = ready(series)))

        // Then
        compose.awaitText("17 Nov 2026 · +1.1 %")
        val hero = hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNode(hasText("96 kg") and hero).assertExists()
        val estimateRow = compose.onNode(hasText("e1RM") and hasText("96 kg") and hasClickAction()).fetchSemanticsNode()
        val weightRow =
            compose
                .onNode(
                    hasText("Top weight") and hasText("90 kg") and hasClickAction(),
                ).fetchSemanticsNode()
        assertTrue(estimateRow.boundsInRoot.top < weightRow.boundsInRoot.top)
    }

    @Test
    fun should_showNoHistoryAndTheUnsyncedNotice_when_noRecordsExist() {
        // Given / When
        show(StatsExerciseState(records = ready(emptyList())), unsynced = 2)

        // Then
        compose.awaitText("No sessions logged yet.")
        compose.onNodeWithText("2 sessions on this device aren't synced yet and aren't counted.").assertExists()
        compose.onNodeWithText("Custom").assertDoesNotExist()
    }

    @Test
    fun should_showStaleAndConnectionCopy_when_onlyRecordsAreHeld() {
        // Given / When
        val since = Instant.parse("2026-11-22T14:02:00Z").toEpochMilliseconds()
        show(
            StatsExerciseState(
                records = StatsView.Ready(listOf(longest), false, since, false),
                progression = StatsView.NeedsConnection,
            ),
        )

        // Then
        compose.awaitText("Stats need a connection.")
        compose.onNodeWithText("Offline · as of 14:02").assertExists()
        compose.onNodeWithText("Records").assertExists()
    }

    @Test
    fun should_showMissingCopy_when_theExerciseDoesNotExist() {
        // Given / When
        show(StatsExerciseState(records = StatsView.NotFound))

        // Then
        compose.awaitText("No stats for this exercise.")
        compose.onNodeWithText("Sessions").assertDoesNotExist()
    }

    @Test
    fun should_keepTheTimeOffCard_when_theServerCannotBeReached() {
        // Given / When: the card reads the mirror, so it stays without records.
        show(
            StatsExerciseState(records = StatsView.NeedsConnection),
            afterBreak = StrengthAfterBreak.LongBreak(199, "2026-06-02"),
        )

        // Then
        compose.awaitText("Stats need a connection.")
        compose.onNodeWithText("Long break").assertExists()
    }

    private fun <T : Any> ready(value: T) = StatsView.Ready(value, false, null, false)
}
