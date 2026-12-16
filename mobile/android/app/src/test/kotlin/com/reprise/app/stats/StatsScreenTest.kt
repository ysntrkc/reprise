package com.reprise.app.stats

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.awaitText
import com.reprise.core.api.model.PersonalRecordResponse
import com.reprise.core.api.model.PersonalRecordResponse.RecordType
import com.reprise.core.stats.StatsView
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class StatsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val since = Instant.parse("2026-11-22T14:02:00Z").toEpochMilliseconds()
    private val bench =
        PersonalRecordResponse("bench", "Bench press", RecordType.MAX_WEIGHT, 90.0, "kg", "2026-11-17")
    private var retries = 0
    private var destination: String? = null

    private fun show(
        state: StatsView<List<PersonalRecordResponse>>,
        unsynced: Int = 0,
    ) = compose.setContent {
        StatsScreen(
            state,
            unsynced,
            WeightUnit.KG,
            onRetry = { retries++ },
            onOpenExercise = { destination = it },
            onOpenBalance = { destination = "balance" },
            onOpenRecovery = { destination = "recovery" },
            onOpenMeasurements = { destination = "measurements" },
            onOpenDiary = { destination = "diary" },
            zone = ZoneId.of("UTC"),
        )
    }

    @Test
    fun should_showTheBoardAndAreaButtons_when_recordsAreReady() {
        // Given
        val older = bench.copy(exerciseId = "squat", exerciseName = "Squat", achievedOn = "2026-11-01")
        val estimate = bench.copy(recordType = RecordType.EST_1_RM, value = 96.0)
        val volume = bench.copy(recordType = RecordType.MAX_VOLUME, value = 420.0)
        show(StatsView.Ready(listOf(older, volume, bench, estimate), false, null, false), unsynced = 1)

        // When / Then
        compose.awaitText("Bench press")
        compose.onNodeWithText("Records").assertExists()
        compose.onNodeWithText("Newest first").assertExists()
        compose.onNodeWithText("1 session on this device isn't synced yet and isn't counted.").assertExists()
        compose.onNodeWithText("17 Nov 2026").assertExists()
        compose.onNodeWithText("e1RM").assertExists()
        compose.onNodeWithText("96 kg").assertExists()
        compose.onNode(hasText("Bench press") and hasText("Top weight") and hasText("90 kg")).assertExists()
        compose.onNodeWithText("Volume").assertDoesNotExist()
        compose.onNodeWithText("Pain and niggles · private").assertExists()
        val ordered =
            listOf(
                "Bench press",
                "Squat",
            ).map {
                compose
                    .onNodeWithText(it)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        assertEquals(ordered.sorted(), ordered)
        compose.onNodeWithText("Bench press").assertHasClickAction().performClick()
        assertEquals("bench", destination)
        compose.onNodeWithText("Muscle balance").assertHasClickAction().performClick()
        assertEquals("balance", destination)
        compose.onNodeWithText("Body measurements").assertHasClickAction().performClick()
        assertEquals("measurements", destination)
        compose.onNodeWithText("Symptom diary").assertHasClickAction().performClick()
        assertEquals("diary", destination)
    }

    @Test
    fun should_showTheLoadingLine_when_noAnswerHasArrived() {
        // Given / When
        show(StatsView.Loading)

        // Then
        compose.awaitText("Loading…")
    }

    @Test
    fun should_showTheEmptyLine_when_noRecordsExist() {
        // Given / When
        show(StatsView.Ready(emptyList(), false, null, false))

        // Then
        compose.awaitText("No records yet — complete a session and your bests appear here.")
    }

    @Test
    fun should_explainBalanceWorksOffline_when_noAnswerIsHeld() {
        // Given / When
        show(StatsView.NeedsConnection)

        // Then
        compose.awaitText("Stats need a connection.")
        compose.onNodeWithText("Muscle balance works offline.").assertExists()
        compose.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun should_keepTheBoardWithoutRetry_when_offlineWithAHeldAnswer() {
        // Given / When
        show(StatsView.Ready(listOf(bench), false, since, false))

        // Then
        compose.awaitText("Offline · as of 14:02")
        compose.onNodeWithText("Bench press").assertExists()
        compose.onNodeWithText("Retry").assertDoesNotExist()
    }

    @Test
    fun should_keepTheBoardAndOfferRetry_when_refreshFails() {
        // Given
        show(StatsView.Ready(listOf(bench), false, since, true))
        compose.awaitText("Couldn't refresh · as of 14:02")

        // When
        compose.onNodeWithText("Retry").assertHasClickAction().performClick()

        // Then
        compose.onNodeWithText("Bench press").assertExists()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun should_offerRetry_when_theFirstRequestFails() {
        // Given
        show(StatsView.Failed("Couldn't reach Reprise."))
        compose.awaitText("Couldn't reach Reprise.")

        // When
        compose.onNodeWithText("Retry").assertHasClickAction().performClick()

        // Then
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun should_explainTheMissingStats_when_theServerReturnsNotFound() {
        // Given / When
        show(StatsView.NotFound)

        // Then
        compose.awaitText("No stats for this exercise.")
        compose.onNodeWithText("Retry").assertDoesNotExist()
    }
}
