package com.reprise.app.session.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.HoldTimer
import com.reprise.core.session.LoggingKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frames 04–07, Focus over the real view model. */
@RunWith(RobolectricTestRunner::class)
class FocusScreenTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig
    private val haptics = mutableListOf<HapticFeedbackType>()
    private var keptOn: () -> Boolean = { false }

    @After
    fun tearDown() = rig.close()

    private val benchId = uuid(601)
    private val bench =
        exercise(
            1,
            0,
            listOf(
                set(10, 0, weightKg = 82.5, reps = 5, completed = true),
                set(11, 1, weightKg = 82.5, reps = 5, completed = true),
                set(12, 2, weightKg = 82.5, reps = 5),
                set(13, 3, weightKg = 82.5, reps = 5),
            ),
            exerciseId = benchId,
            targetSets = 4,
            targetReps = 5,
            note = "Shoulder blades back, feet planted.",
        )
    private val press = exercise(2, 1, listOf(set(20, weightKg = 40.0, reps = 8)), customName = "Overhead press")

    private fun show(
        vararg exercises: com.reprise.core.session.SessionExercise,
        before: () -> Unit = {},
    ) {
        rig = SessionRig(session(*exercises))
        rig.exercise(benchId, "Bench press", "barbell")
        before()
        compose.setContent {
            val view = LocalView.current
            keptOn = { view.keepScreenOn }
            CompositionLocalProvider(
                LocalHapticFeedback provides
                    object : HapticFeedback {
                        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                            haptics += hapticFeedbackType
                        }
                    },
            ) { SessionScreen(rig.viewModel, onBack = {}) }
        }
        compose.await { rig.viewModel.model.value != null }
    }

    @Test
    fun should_drawFrame04_when_aStrengthExerciseIsFocused() {
        // Given / When
        show(bench, press)

        // Then: header, eyebrow, name, cue
        compose.awaitText("Bench press")
        compose.onNodeWithText("1 of 2").assertExists()
        compose.onNodeWithText("38:12").assertExists()
        compose.onNodeWithText("Next: Overhead press").assertExists()
        compose.onNodeWithText("4 × 5 · REST 2:00").assertExists()
        compose.onNodeWithText("Shoulder blades back, feet planted.").assertExists()
        // The load visual: the bar and what goes on each side
        compose.onNodeWithText("20 kg bar · per side 25 · 5 · 1.25").assertExists()
        // The ledger: logged sets summarised, the live one open
        assertEquals(2, compose.onAllNodes(hasContentDescription("Logged")).fetchSemanticsNodes().size)
        // Two logged rows and the upcoming set 4, which shows its carried values as SetLedger does
        assertEquals(
            3,
            compose.onAllNodes(hasText("82.5 kg · 5 reps"), useUnmergedTree = true).fetchSemanticsNodes().size,
        )
        compose.onNode(hasSetTextAction() and hasText("Reps")).assertExists()
        compose.onNodeWithText("Log set 3").assertExists()
        compose.onNodeWithText("Add set").performScrollTo().assertExists()
    }

    @Test
    fun should_logTheSetWithAConfirmingBuzz_when_logSetIsTapped() {
        // Given
        show(bench, press)

        // When
        compose.onNodeWithText("Log set 3").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .completed
        }
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics)
        // The rest that follows stands in for the next Log set
        compose.awaitText("Rest · next Bench press · set 4")
    }

    @Test
    fun should_writeTheReps_when_theLiveFieldIsEdited() {
        // Given
        show(bench, press)

        // When
        compose.onNode(hasSetTextAction() and hasText("Reps")).performTextReplacement("6")

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .reps == 6
        }
    }

    @Test
    fun should_showOneEffortScale_when_effortFieldsAreOn() {
        // Given: the switch is on in Settings
        show(bench, press, before = { runBlocking { rig.prefs.setEffort(true) } })

        // Then: both offered while neither has a value
        compose.await { compose.onAllNodes(hasSetTextAction() and hasText("RPE")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and hasText("RIR · reps in reserve")).assertExists()

        // When
        compose.onNode(hasSetTextAction() and hasText("RIR · reps in reserve")).performTextReplacement("2")

        // Then: the other hides once one has a value
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .rir == 2.0
        }
        compose.await { compose.onAllNodes(hasSetTextAction() and hasText("RPE")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_hideRir_when_rpeHasAValue() {
        // Given
        show(bench, press, before = { runBlocking { rig.prefs.setEffort(true) } })
        compose.await { compose.onAllNodes(hasSetTextAction() and hasText("RPE")).fetchSemanticsNodes().isNotEmpty() }

        // When
        compose.onNode(hasSetTextAction() and hasText("RPE")).performTextReplacement("8")

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .rpe == 8.0
        }
        compose.await {
            compose.onAllNodes(hasSetTextAction() and hasText("RIR · reps in reserve")).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun should_notBuzz_when_thePrimaryOnlyMoves() {
        // Given: every set of the first exercise is logged
        val done = exercise(1, 0, listOf(set(10, weightKg = 80.0, reps = 5, completed = true)), exerciseId = benchId)
        show(done, press)
        rig.viewModel.focus(done.id)

        // When
        compose.awaitText("Next: Overhead press")
        compose.onAllNodes(hasText("Next: Overhead press"))[1].performClick()

        // Then
        compose.awaitText("Log set 1")
        assertEquals(emptyList<HapticFeedbackType>(), haptics)
    }

    @Test
    fun should_askForNoEffort_when_effortFieldsAreOff() {
        // Given / When
        show(bench, press)

        // Then
        compose.onNode(hasSetTextAction() and hasText("RPE")).assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("RIR · reps in reserve")).assertDoesNotExist()
    }

    @Test
    fun should_addASet_when_addSetIsTapped() {
        // Given
        show(bench, press)

        // When
        compose.onNodeWithText("Add set").performScrollTo().performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets.size == 5
        }
    }

    @Test
    fun should_showEachLoadPicture_when_theEquipmentDiffers() {
        // Given: dumbbells, a cable stack and bodyweight
        val db = uuid(602)
        val cable = uuid(603)
        val pull = uuid(604)
        val curl = exercise(1, 0, listOf(set(10, weightKg = 17.5, reps = 10).copy(perSide = true)), exerciseId = db)
        val fly = exercise(2, 1, listOf(set(20, weightKg = 17.5, reps = 12)), exerciseId = cable)
        val chin = exercise(3, 2, listOf(set(30, weightKg = 5.0, reps = 6)), exerciseId = pull, bodyweight = true)
        show(curl, fly, chin) {
            rig.exercise(db, "Hammer curl", "dumbbell")
            rig.exercise(cable, "Cable fly", "cable")
            rig.exercise(pull, "Pull-up", "body only")
        }

        // Then / When / Then
        compose.awaitText("17.5 kg · each hand · 35 kg total")
        rig.viewModel.move(1)
        compose.awaitText("pin at plate 4 of 12 · 5 kg plates")
        rig.viewModel.move(1)
        compose.awaitText("+5 kg · added to bodyweight")
    }

    @Test
    fun should_runAndStopTheHold_when_aHoldIsLogged() {
        // Given: frame 06
        val plank =
            exercise(
                1,
                0,
                List(2) {
                    set(10 + it, it, durationSeconds = 60)
                },
                kind = LoggingKind.HOLD,
                targetSets = 2,
                targetDurationSeconds = 60,
            )
        show(plank)

        // When
        compose.onNodeWithText("Start hold, set 1").performClick()

        // Then: the clock counts from the stored start
        compose.await { rig.holdTimer() != null }
        rig.now = kotlin.time.Instant.fromEpochMilliseconds(rig.now.toEpochMilliseconds() + 42_000)
        // The screen re-reads the clock once a second; the test's frame clock has to see that second pass.
        compose.mainClock.advanceTimeBy(1_000)
        compose.awaitText("Stop at 0:42")
        compose.onNodeWithText("0:42", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("HOLDING · SET 1").assertExists()

        // When
        compose.onNodeWithText("Stop at 0:42").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .durationSeconds == 42
        }
        assertEquals(listOf(HapticFeedbackType.Confirm, HapticFeedbackType.Confirm), haptics)
    }

    @Test
    fun should_keepCountingTheHold_when_theScreenIsBuiltAgain() {
        // Given: a hold started before the process died
        val plank = exercise(1, 0, listOf(set(10)), kind = LoggingKind.HOLD)
        show(plank, before = {
            runBlocking {
                rig.prefs.setHoldTimer(
                    HoldTimer(
                        uuid(10),
                        rig.now.toEpochMilliseconds() - 5_000,
                    ),
                )
            }
        })

        // Then
        compose.awaitText("Stop at 0:05")
    }

    @Test
    fun should_askForCardioFields_when_cardioIsFocused() {
        // Given: frame 07
        val row = exercise(1, 0, listOf(set(10, durationSeconds = 600, distanceKm = 2.4)), kind = LoggingKind.CARDIO)
        show(row)

        // Then: time, distance, rpm, and no load picture
        compose.awaitText("Last exercise")
        compose.onNode(hasSetTextAction() and hasText("time")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("km")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("rpm")).assertExists()
        compose.onNodeWithText("10:00").assertExists()

        // When
        compose.onNode(hasSetTextAction() and hasText("time")).performTextReplacement("12:30")

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .durationSeconds == 750
        }
    }

    @Test
    fun should_moveToTheNextExercise_when_swipedLeft() {
        // Given
        show(bench, press)
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithTag(FOCUS_REGION).performTouchInput {
            down(centerRight.copy(x = width * 0.8f))
            moveTo(centerLeft.copy(x = width * 0.2f))
            up()
        }

        // Then
        compose.await {
            rig.viewModel.model.value
                ?.currentIndex == 1
        }
    }

    @Test
    fun should_leaveTheSwipeToTheSystem_when_itStartsAtTheEdge() {
        // Given
        show(bench, press)
        compose.awaitText("Bench press")

        // When: from within 24 dp of the right edge
        compose.onNodeWithTag(FOCUS_REGION).performTouchInput {
            down(centerRight.copy(x = width - 4f))
            moveTo(centerLeft.copy(x = width * 0.2f))
            up()
        }

        // Then
        compose.waitForIdle()
        assertEquals(
            0,
            rig.viewModel.model.value
                ?.currentIndex,
        )
    }

    @Test
    fun should_openTheList_when_pulledDownAtTheTop() {
        // Given
        show(bench, press)
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithTag(FOCUS_REGION).performTouchInput { swipeDown(top + 10f, top + 400f) }

        // Then
        compose.await { rig.viewModel.view == SessionView.LIST }
    }

    @Test
    fun should_openTheList_when_thePositionIsTapped() {
        // Given
        show(bench, press)

        // When
        compose.onNodeWithText("1 of 2").performClick()

        // Then
        compose.await { rig.viewModel.view == SessionView.LIST }
        compose.awaitText("Back to set 3 · Bench press")
    }

    @Test
    fun should_keepTheScreenOn_when_anOpenSessionIsShown() {
        // Given
        var shown by mutableStateOf(true)
        rig = SessionRig(session(bench))
        compose.setContent {
            val view = LocalView.current
            keptOn = { view.keepScreenOn }
            if (shown) SessionScreen(rig.viewModel, onBack = {})
        }
        compose.await { rig.viewModel.model.value != null }

        // Then
        compose.await { keptOn() }

        // When
        shown = false

        // Then
        compose.await { !keptOn() }
    }

    @Test
    fun should_claimTheRestAlert_when_itsSessionIsOnScreenAndNotOtherwise() {
        // Given: the app's activity is started, as it is under the compose rule
        com.reprise.app.session.rest.Foreground
            .started()
        var shown by mutableStateOf(true)
        rig = SessionRig(session(bench))
        compose.setContent { if (shown) SessionScreen(rig.viewModel, onBack = {}) }
        compose.await { rig.viewModel.model.value != null }

        // Then: this session's rest buzzes on screen; another session's still alerts
        compose.await {
            com.reprise.app.session.rest.Foreground
                .shows(rig.id)
        }
        assertFalse(
            com.reprise.app.session.rest.Foreground
                .shows("another"),
        )

        // When: back to Train, History or Settings, with the app still on screen
        shown = false

        // Then: nothing on screen buzzes for it, so the notification must
        compose.await {
            !com.reprise.app.session.rest.Foreground
                .shows(rig.id)
        }
        com.reprise.app.session.rest.Foreground
            .stopped()
    }

    @Test
    fun should_letTheScreenSleep_when_theSessionIsCompleted() {
        // Given / When
        rig = SessionRig(session(bench, status = com.reprise.core.session.SessionStatus.COMPLETED))
        compose.setContent {
            val view = LocalView.current
            keptOn = { view.keepScreenOn }
            SessionScreen(rig.viewModel, onBack = {})
        }
        compose.await { rig.viewModel.model.value != null }

        // Then
        compose.waitForIdle()
        assertFalse(keptOn())
    }
}
