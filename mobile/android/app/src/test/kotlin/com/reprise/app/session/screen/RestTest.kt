package com.reprise.app.session.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.RestTimer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

/** Frames 11–12: the rest bar in place of the primary, and the rest screen. */
@RunWith(RobolectricTestRunner::class)
class RestTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig
    private var buzzes = 0

    @After
    fun tearDown() = rig.close()

    private val bench =
        exercise(
            1,
            0,
            listOf(
                set(10, 0, weightKg = 82.5, reps = 5, completed = true),
                set(11, 1, weightKg = 82.5, reps = 5, completed = true),
                set(12, 2, weightKg = 82.5, reps = 5, completed = true),
                set(13, 3, weightKg = 82.5, reps = 5),
            ),
            customName = "Bench press",
            targetSets = 4,
            targetReps = 5,
        )

    private val nowMs get() = rig.now.toEpochMilliseconds()

    private fun later(ms: Long) {
        rig.now = Instant.fromEpochMilliseconds(nowMs + ms)
        compose.mainClock.advanceTimeBy(1_000)
    }

    /** A rest started 13 s ago, 2:00 long: 1:47 left. */
    private fun show(timer: (Long) -> RestTimer? = { RestTimer(rig.id, it + 107_000, null, 120_000) }) {
        rig = SessionRig(session(bench))
        timer(rig.now.toEpochMilliseconds())?.let { runBlocking { rig.prefs.setRestTimer(it) } }
        compose.setContent { Screen() }
        compose.await { rig.viewModel.model.value != null }
    }

    @Composable
    private fun Screen() =
        CompositionLocalProvider(
            LocalHapticFeedback provides
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        if (hapticFeedbackType == HapticFeedbackType.LongPress) buzzes++
                    }
                },
        ) { SessionScreen(rig.viewModel, onBack = {}) }

    @Test
    fun should_drawFrame11_when_aRestIsRunning() {
        // Given / When
        show()

        // Then: the bar stands in for the primary
        compose.awaitText("1:47")
        compose.onNodeWithText("Rest · next Bench press · set 4").assertExists()
        compose.onNodeWithContentDescription("Rest 1 minute 47 seconds left, open rest screen").assertExists()
        compose.onNodeWithText("−30 s").assertExists()
        compose.onNodeWithText("+30 s").assertExists()
        compose.onNodeWithText("Skip").assertExists()
        compose.onNodeWithText("Log set 4").assertDoesNotExist()
    }

    @Test
    fun should_moveTheEnd_when_thirtySecondsAreAddedOrTaken() {
        // Given
        show()
        compose.awaitText("1:47")

        // When
        compose.onNodeWithText("+30 s").performClick()

        // Then: the stored end moves, and the total grows to fit
        compose.await { rig.restTimer()?.endsAt == nowMs + 137_000 }
        compose.awaitText("2:17")
        assertEquals(137_000, rig.restTimer()!!.totalMs)

        // When
        compose.onNodeWithText("−30 s").performClick()

        // Then
        compose.await { rig.restTimer()?.endsAt == nowMs + 107_000 }
    }

    @Test
    fun should_giveThePrimaryBack_when_theRestIsSkipped() {
        // Given
        show()
        compose.awaitText("1:47")

        // When
        compose.onNodeWithText("Skip").performClick()

        // Then
        compose.await { rig.restTimer() == null }
        compose.awaitText("Log set 4")
    }

    @Test
    fun should_endInThePrimaryColourAndBuzzOnce_when_theRestRunsOut() {
        // Given
        show()
        compose.awaitText("1:47")

        // When
        later(107_000)

        // Then
        compose.awaitText("0:00")
        compose.onNodeWithText("Rest is over · next Bench press · set 4").assertExists()
        compose.onNodeWithText("Done").assertExists()
        compose.onNodeWithText("−30 s").assertDoesNotExist()
        later(1_000)
        compose.waitForIdle()
        assertEquals(1, buzzes)

        // When
        compose.onNodeWithText("Done").performClick()

        // Then
        compose.await { rig.restTimer() == null }
    }

    @Test
    fun should_notBuzz_when_theRestWasAlreadyOverOnOpening() {
        // Given / When: a rest that ended before the screen was built
        show { RestTimer(rig.id, it - 5_000, null, 60_000) }

        // Then
        compose.awaitText("0:00")
        later(1_000)
        compose.waitForIdle()
        assertEquals(0, buzzes)
    }

    @Test
    fun should_ignoreARest_when_itBelongsToAnotherSession() {
        // Given / When
        show { RestTimer(uuid(999), it + 60_000, null, 60_000) }

        // Then
        compose.awaitText("Log set 4")
        assertNull(
            rig.viewModel.model.value!!
                .rest,
        )
    }

    @Test
    fun should_drawFrame12AndPause_when_theRestScreenIsOpened() {
        // Given
        show()
        compose.awaitText("1:47")

        // When
        compose.onNodeWithContentDescription("Rest 1 minute 47 seconds left, open rest screen").performClick()

        // Then
        compose.awaitText("of 2:00")
        compose.onNodeWithText("REST").assertExists()
        compose.onNodeWithText("Next: Bench press · set 4").assertExists()
        compose.onNodeWithText("82.5 kg × 5").assertExists()
        compose.onNodeWithText("Start set 4").assertExists()

        // When
        compose.onNodeWithText("Pause").performClick()

        // Then: the remaining time is held, the end is gone
        compose.await { rig.restTimer()?.remainingMs == 107_000L }
        assertNull(rig.restTimer()!!.endsAt)
        compose.awaitText("PAUSED")
        later(10_000)
        compose.onNodeWithText("1:47").assertExists()

        // When
        compose.onNodeWithText("Resume").performClick()

        // Then
        compose.await { rig.restTimer()?.endsAt == nowMs + 107_000 }
    }

    @Test
    fun should_stopTheRestAndClose_when_theNextSetIsStarted() {
        // Given
        show()
        compose.awaitText("1:47")
        compose.onNodeWithContentDescription("Rest 1 minute 47 seconds left, open rest screen").performClick()
        compose.awaitText("Start set 4")

        // When
        compose.onNodeWithText("Start set 4").performClick()

        // Then
        compose.await { rig.restTimer() == null }
        compose.awaitText("Log set 4")
        compose.onNodeWithText("of 2:00").assertDoesNotExist()
    }

    @Test
    fun should_offerDoneOnTheRestScreen_when_theRestRunsOut() {
        // Given
        show()
        compose.awaitText("1:47")
        compose.onNodeWithContentDescription("Rest 1 minute 47 seconds left, open rest screen").performClick()
        compose.awaitText("Start set 4")

        // When
        later(107_000)

        // Then
        compose.awaitText("Rest is over · next Bench press · set 4")
        compose.onNodeWithText("Done").assertExists()
        compose.onNodeWithText("Pause").assertDoesNotExist()
        compose.onNodeWithText("Start set 4").assertDoesNotExist()
    }

    @Test
    fun should_keepTheRest_when_theRestScreenIsHidden() {
        // Given
        show()
        compose.awaitText("1:47")
        compose.onNodeWithContentDescription("Rest 1 minute 47 seconds left, open rest screen").performClick()
        compose.awaitText("of 2:00")

        // When
        compose.onNodeWithText("Hide").performClick()

        // Then
        compose.await { compose.onAllNodes(hasText("of 2:00")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Rest · next Bench press · set 4").assertExists()
    }

    @Test
    fun should_sayPausedOnTheBar_when_aPausedRestIsHidden() {
        // Given
        show { RestTimer(rig.id, null, 50_000, 120_000) }

        // When / Then
        compose.awaitText("Paused · next Bench press · set 4")
        later(5_000)
        compose.onNodeWithText("0:50").assertExists()
    }

    @Test
    fun should_sayNoNext_when_everySetIsLogged() {
        // Given: the last set logged, a rest still running
        rig = SessionRig(session(bench.copy(sets = bench.sets.map { it.copy(completed = true) })))
        runBlocking { rig.prefs.setRestTimer(RestTimer(rig.id, rig.now.toEpochMilliseconds() + 60_000, null, 60_000)) }
        compose.setContent { Screen() }

        // When / Then
        compose.awaitText("Rest")
        compose.onNodeWithText("1:00").assertExists()

        // When: the rest screen has no set to start
        compose.onNodeWithContentDescription("Rest 1 minute left, open rest screen").performClick()

        // Then
        compose.awaitText("End rest")
        compose.onNodeWithText("Next:", substring = true).assertDoesNotExist()
    }
}
