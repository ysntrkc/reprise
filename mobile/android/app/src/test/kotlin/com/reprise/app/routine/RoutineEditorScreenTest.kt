package com.reprise.app.routine

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.ui.DROP_LINE
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.session.LoggingKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoutineEditorScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = RoutineEditorRig()
    private val haptics = mutableListOf<HapticFeedbackType>()
    private val feedback =
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                haptics += hapticFeedbackType
            }
        }

    @After
    fun tearDown() = rig.close()

    private fun show(editor: RoutineEditorViewModel) {
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides feedback) {
                RoutineEditorScreen(editor, onBack = {})
            }
        }
    }

    @Test
    fun should_showTheCollapsedEditor_when_openedFromTrain() {
        // Given
        rig.seed(RoutineDraft("Pull A", exercises = listOf(lift())))

        // When
        show(rig.editor())

        // Then
        compose.awaitText("Deadlift")
        compose.onNodeWithText("Pull A").assertExists()
        compose.onNodeWithText("3 × 5 · 140 kg · rest 3:00").assertExists()
        compose.onNodeWithText("Add description").assertExists()
        compose.onNodeWithText("Add exercise").assertExists()
        compose.onNodeWithText("Save").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to Train").assertIsDisplayed()
    }

    @Test
    fun should_showSetAndSaveErrors_when_aLiftHasIncompleteReps() {
        // Given
        rig.seed(RoutineDraft("Pull A", exercises = listOf(lift(missing = true))))
        show(rig.editor())
        compose.awaitText("Deadlift")

        // When
        compose.onNodeWithText("Save").performClick()

        // Then
        compose.awaitText("Not saved: some sets have no reps.")
        compose.onNodeWithText("Give set 3 its reps, or clear them all").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Set 3 reps").assertExists()
        compose.onNodeWithText("Bodyweight").assertExists()
        compose.onNodeWithText("Add set").assertExists()
    }

    @Test
    fun should_showHoldAndCardioTargetsInMinutesAndSeconds_when_bothAreOpen() {
        // Given
        val hold =
            RoutineEntry(
                "hold",
                customName = "Dead hang",
                orderIndex = 0,
                kind = LoggingKind.HOLD,
                targetSets = 2.0,
                targetDurationSeconds = 45.0,
                targetRestSeconds = 90.0,
            )
        val cardio =
            hold.copy(
                id = "cardio",
                customName = "Rowing machine",
                orderIndex = 1,
                kind = LoggingKind.CARDIO,
                targetSets = 1.0,
                targetDurationSeconds = 1200.0,
                targetRestSeconds = null,
            )
        rig.seed(RoutineDraft("Timed", exercises = listOf(hold, cardio)))
        show(rig.editor())
        compose.awaitText("Dead hang")

        // When
        compose.onNodeWithText("Dead hang").performClick()
        compose.onNodeWithText("Rowing machine").performScrollTo().performClick()

        // Then
        compose.onNode(hasSetTextAction() and hasText("0:45")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("20:00")).assertExists()
        compose.onNodeWithText("Default").assertExists()
        compose
            .onNodeWithText(
                "A hold is timed on the session screen. Time per set is minutes and seconds.",
            ).assertExists()
        compose
            .onNodeWithText(
                "Distance and pace are logged in the session. Default rest is the one in Settings → Logging.",
            ).performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun should_commitFocusedTimeAndDefaultRest_when_savingATimedEntry() {
        // Given
        val hold = lift().copy(kind = LoggingKind.HOLD, targetDurationSeconds = 45.0)
        rig.seed(RoutineDraft("Timed", exercises = listOf(hold)))
        val editor = rig.editor()
        show(editor)
        compose.awaitText("Deadlift")
        compose.onNodeWithText("Deadlift").performClick()

        // When
        compose.onNodeWithContentDescription("Rest, 3:00").performClick()
        compose.onNodeWithText("Default").performClick()
        compose.onNodeWithContentDescription("Time per set").performTextReplacement("2:05")
        compose.onNodeWithText("Save").performClick()
        compose.await { editor.savedId != null }

        // Then
        val entry = editor.draft!!.exercises.single()
        assertEquals(125.0, entry.targetDurationSeconds)
        assertNull(entry.targetRestSeconds)
    }

    @Test
    fun should_keepShowingMinutesAndSeconds_when_aTargetExceedsAnHour() {
        // Given
        val interval = lift().copy(kind = LoggingKind.CARDIO, targetDurationSeconds = 3665.0)
        rig.seed(RoutineDraft("Timed", exercises = listOf(interval)))
        show(rig.editor())
        compose.awaitText("Deadlift")

        // When
        compose.onNodeWithText("Deadlift").performClick()

        // Then
        compose.onNode(hasSetTextAction() and hasText("61:05")).assertExists()
    }

    @Test
    fun should_openThePickerInAddMode_when_addingAnExercise() {
        // Given
        rig.catalogue()
        show(rig.editor(id = null))
        compose.awaitText("Add exercise")

        // When
        compose.onNodeWithText("Add exercise").performClick()
        compose.awaitText("Search exercises")
        compose.onNode(hasSetTextAction() and hasText("Search exercises")).performTextInput("Bench")
        compose.awaitText("Bench press")
        compose.onNodeWithText("Bench press").performClick()

        // Then
        compose.awaitText("Bodyweight")
        compose.onNodeWithText("Bench press").assertExists()
    }

    @Test
    fun should_showTheSessionNotice_when_arrivingFromSaveAsRoutine() {
        // Given
        rig.seed(RoutineDraft("Push B"))

        // When
        show(rig.editor(day = "2026-11-16"))

        // Then
        compose.awaitText("Saved from your session on Mon 16 Nov. Check the targets, then use it from Train.")
    }

    @Test
    fun should_moveAnEntireSuperset_when_aCollapsedMemberIsHeldAndDragged() {
        // Given
        val editor = showOrder(linked = true)
        val member = compose.onNodeWithContentDescription("Open Curl")
        member.performScrollTo()
        val startY = member.fetchSemanticsNode().positionInRoot.y

        // When
        member.performTouchInput {
            down(center)
        }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithTag(DROP_LINE).assertExists()
        compose.onNodeWithText("held · dragging").assertExists()
        member.performTouchInput { moveBy(Offset(0f, -1500f)) }
        compose.onNodeWithTag(DROP_LINE).assertExists()
        assertTrue(member.fetchSemanticsNode().positionInRoot.y < startY)
        member.performTouchInput { up() }

        // Then
        member.assertExists()
        assertEquals(listOf("Row", "Curl", "Deadlift"), names(editor))
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        assertEquals(listOf(0, 1, 2), editor.draft!!.exercises.map { it.orderIndex })
        assertEquals(listOf("pair", "pair", null), editor.draft!!.exercises.map { it.supersetGroup })
    }

    @Test
    fun should_moveAnExerciseImmediately_when_itsHandleIsDragged() {
        // Given
        val editor = showOrder()
        val handle = compose.onNodeWithContentDescription("Drag Row")
        handle.performScrollTo()

        // When
        handle.performTouchInput {
            down(center)
            moveBy(Offset(0f, -500f))
        }
        compose.onNodeWithTag(DROP_LINE).assertExists()
        handle.performTouchInput { up() }

        // Then
        assertEquals(listOf("Row", "Deadlift", "Curl"), names(editor))
    }

    @Test
    fun should_scrollWithoutReordering_when_aCollapsedEntryIsSwipedBriefly() {
        // Given
        val editor = showOrder(extra = 7)
        val entry = compose.onNodeWithContentDescription("Open Row")
        val initialY = entry.fetchSemanticsNode().positionInRoot.y
        val initialOrder = names(editor)

        // When
        entry.performTouchInput {
            down(center)
            moveBy(Offset(0f, -130f), delayMillis = 90)
            up()
        }

        // Then
        assertTrue(entry.fetchSemanticsNode().positionInRoot.y < initialY)
        compose.onNodeWithTag(DROP_LINE).assertDoesNotExist()
        assertEquals(initialOrder, names(editor))
    }

    @Test
    fun should_moveAnOpenEntryBothWays_when_itsArrowsAreUsed() {
        // Given / When
        val editor = showOrder()
        val row = compose.onNodeWithContentDescription("Open Row").performScrollTo()
        row.performTouchInput { click(center) }
        compose.onNodeWithContentDescription("Move Row up").performScrollTo().performClick()

        // Then
        assertEquals(listOf("Row", "Deadlift", "Curl"), names(editor))

        // When / Then
        compose.onNodeWithContentDescription("Move Row down").performScrollTo().performClick()
        assertEquals(listOf("Deadlift", "Row", "Curl"), names(editor))
    }

    private fun showOrder(
        linked: Boolean = false,
        extra: Int = 0,
    ): RoutineEditorViewModel {
        val pair = "pair".takeIf { linked }
        val entries =
            listOf(
                lift(),
                lift().copy(id = "row", customName = "Row", orderIndex = 1, supersetGroup = pair),
                lift().copy(id = "curl", customName = "Curl", orderIndex = 2, supersetGroup = pair),
            ) + List(extra) { lift().copy(id = "extra-$it", customName = "Extra $it", orderIndex = 3 + it) }
        rig.seed(RoutineDraft("Pull A", exercises = entries))
        return rig.editor().also {
            show(it)
            compose.awaitText("Row")
        }
    }

    private fun names(editor: RoutineEditorViewModel) = editor.draft!!.exercises.map { it.customName }
}
