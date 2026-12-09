package com.reprise.app.session.screen

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SessionStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/** Frames 14–15: the List view and Edit, over the real view model. */
@RunWith(RobolectricTestRunner::class)
class SessionListTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig
    private var backs = 0
    private var deleted = 0

    @After
    fun tearDown() = rig.close()

    private val gym = uuid(700)
    private val push = uuid(800)
    private val bench =
        exercise(
            1,
            0,
            List(4) { set(10 + it, it, weightKg = 82.5, reps = 5, completed = true) },
            customName = "Bench press",
        )
    private val press =
        exercise(
            2,
            1,
            listOf(
                set(20, 0, weightKg = 50.0, reps = 7, completed = true),
                set(21, 1, weightKg = 50.0, reps = 6),
                set(22, 2, weightKg = 50.0, reps = 6),
            ),
            customName = "Overhead press",
        )
    private val fly =
        exercise(
            3,
            2,
            List(3) {
                set(30 + it, it)
            },
            customName = "Cable fly",
            supersetGroup = uuid(90),
            targetSets = 3,
            targetReps = 12,
        )
    private val pushdown =
        exercise(
            4,
            3,
            List(3) {
                set(40 + it, it)
            },
            customName = "Triceps pushdown",
            supersetGroup = uuid(90),
            targetSets = 3,
            targetReps = 12,
        )
    private val plank =
        exercise(
            5,
            4,
            List(3) {
                set(50 + it, it)
            },
            customName = "Plank",
            kind = LoggingKind.HOLD,
            targetSets = 3,
            targetDurationSeconds = 60,
        )
    private val rowing =
        exercise(
            6,
            5,
            listOf(set(60, 0, durationSeconds = 600)),
            customName = "Rowing machine",
            kind = LoggingKind.CARDIO,
        )

    private fun show(
        draft: com.reprise.core.session.Session =
            session(bench, press, fly, pushdown, plank, rowing, placeId = gym, routineId = push),
    ) {
        rig = SessionRig(draft)
        rig.routine(push, """{"name":"Push A","exercises":[]}""")
        rig.place(gym, """{"name":"Gym","archived":false,"mode":"INFERRED"}""")
        rig.place(uuid(701), """{"name":"Garage","archived":false,"mode":"INFERRED"}""")
        compose.setContent { SessionScreen(rig.viewModel, onBack = { backs++ }, onDeleted = { deleted++ }) }
        // The place and routine rows arrive after the session's own.
        compose.await {
            rig.viewModel.model.value?.let { m ->
                (draft.placeId == null || m.placeName != null) && (draft.routineId == null || m.title == "Push A")
            } == true
        }
        rig.viewModel.showList()
        compose.awaitText(if (draft.routineId == null) "Workout" else "Push A")
    }

    @Test
    fun should_drawFrame14_when_theListIsShown() {
        // Given / When
        show()

        // Then: the bar, the facts, the blocks and their states
        compose.awaitText("Push A")
        compose.onNodeWithContentDescription("Back to Train").assertExists()
        compose.onNodeWithText("Edit").assertExists()
        compose
            .onNodeWithText(
                sessionDateLine("2026-11-14", "2026-11-14T15:00:00Z", ZoneId.systemDefault()),
            ).assertExists()
        compose.onNodeWithText("Gym").assertExists()
        compose.onNodeWithText("· 5 of 17 sets · 38:12").assertExists()
        compose.onNodeWithText("+ Session note").assertExists()
        compose.onNodeWithText("4 of 4 sets · top 82.5 kg").assertExists()
        compose.onNodeWithText("Done").assertExists()
        compose.onNodeWithText("1 of 3 sets · top 50 kg").assertExists()
        compose.onNodeWithText("Now").assertExists()
        compose.onNodeWithText("SUPERSET").assertExists()
        assertEquals(2, compose.onAllNodesWithText("3 × 12 planned").fetchSemanticsNodes().size)
        compose.onNodeWithText("3 × 1:00 planned").assertExists()
        compose.onNodeWithText("1 × 10:00 planned").performScrollTo().assertExists()
        // The current card's ledger, read only
        compose.onNodeWithText("7 reps").assertExists()
        compose.onNodeWithText("Add exercise").performScrollTo().assertExists()
        compose.onNodeWithText("Complete session").assertExists()
        compose.onNodeWithText("Delete").assertExists()
        compose.onNodeWithText("Back to set 2 · Overhead press").assertExists()
    }

    @Test
    fun should_sayStarted_when_aSetIsLoggedButTheExerciseIsNotCurrent() {
        // Given: the bench press half done, the press current
        show(session(bench.copy(sets = bench.sets.mapIndexed { i, s -> s.copy(completed = i < 2) }), press))
        rig.viewModel.focus(press.id)
        rig.viewModel.showList()

        // When / Then
        compose.awaitText("Started")
    }

    @Test
    fun should_openFocus_when_aCardIsTapped() {
        // Given
        show()
        compose.awaitText("Plank")

        // When
        compose.onNodeWithText("Plank").performClick()

        // Then
        compose.await { rig.viewModel.view == SessionView.FOCUS }
        assertEquals(
            plank.id,
            rig.viewModel.model.value!!
                .focus!!
                .exercise.id,
        )
    }

    @Test
    fun should_goBack_when_theBackArrowIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithContentDescription("Back to Train").performClick()

        // Then
        assertEquals(1, backs)
    }

    @Test
    fun should_moveThePlace_when_anotherIsChosen() {
        // Given
        show()

        // When
        compose.onNodeWithText("Gym").performClick()
        compose.onNodeWithText("Garage").performClick()

        // Then
        compose.await { rig.stored().placeId == uuid(701) }

        // When: no place
        compose.awaitText("Garage")
        compose.onNodeWithText("Garage").performClick()
        compose.onNodeWithText("No place").performClick()

        // Then
        compose.await { rig.stored().placeId == null }
        compose.awaitText("No place")
    }

    @Test
    fun should_changeTheDay_when_anotherIsPicked() {
        // Given
        show()

        // When: the 13th, from the date picker
        compose
            .onNodeWithText(
                sessionDateLine("2026-11-14", "2026-11-14T15:00:00Z", ZoneId.systemDefault()),
            ).performClick()
        compose.onNodeWithText("Friday, November 13, 2026", substring = true).performClick()
        compose.onNodeWithText("OK").performClick()

        // Then
        compose.await { rig.stored().performedOn == "2026-11-13" }
    }

    @Test
    fun should_keepTheDay_when_thePickerIsCancelled() {
        // Given
        show()

        // When
        compose
            .onNodeWithText(
                sessionDateLine("2026-11-14", "2026-11-14T15:00:00Z", ZoneId.systemDefault()),
            ).performClick()
        compose.onNodeWithText("Friday, November 13, 2026", substring = true).performClick()
        compose.onNodeWithText("Cancel").performClick()

        // Then
        compose.waitForIdle()
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_writeTheSessionNote_when_typed() {
        // Given
        show()

        // When
        compose.onNodeWithText("+ Session note").performClick()
        compose.onNodeWithText("Session note").performTextInput("Felt strong")

        // Then
        compose.await { rig.stored().note == "Felt strong" }
        compose.onNodeWithText("Felt strong").assertExists()
    }

    @Test
    fun should_showTheNote_when_theSessionHasOne() {
        // Given / When
        show(session(bench, press).copy(note = "Low sleep"))

        // Then
        compose.awaitText("Low sleep")
        compose.onNodeWithText("+ Session note").assertDoesNotExist()
    }

    @Test
    fun should_completeTheSession_when_completeIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithText("Complete session").performScrollTo().performClick()

        // Then
        compose.await { rig.stored().status == SessionStatus.COMPLETED }
    }

    @Test
    fun should_askThenDelete_when_deleteIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithText("Delete").performScrollTo().performClick()

        // Then: frame 14's confirm
        compose.awaitText("Delete this session? Its exercises and sets are deleted too.")

        // When: thought better of it
        compose.onNodeWithText("Cancel").performClick()

        // Then
        compose.await { compose.onAllNodes(hasText("Confirm delete")).fetchSemanticsNodes().isEmpty() }
        assertTrue(rig.storedOrNull() != null)

        // When
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Confirm delete").performClick()

        // Then
        compose.await { deleted == 1 }
        assertNull(rig.storedOrNull())
    }

    @Test
    fun should_offerNoEditOrAdd_when_theSessionIsCompleted() {
        // Given / When
        show(session(bench, press, status = SessionStatus.COMPLETED, routineId = push))

        // Then: frame 19 in place of the list, no edits
        compose.awaitText("Read-only. Reopen is offered for 48 hours after completing.")
        compose.onNodeWithText("Edit").assertDoesNotExist()
        compose.onNodeWithText("Add exercise").assertDoesNotExist()
        compose.onNodeWithText("Complete session").assertDoesNotExist()
        compose.onNodeWithText("+ Session note").assertDoesNotExist()
        compose.onNodeWithText("4 × 82.5 kg × 5").assertExists()
        compose.onNodeWithText("50 kg × 7").assertExists()
    }

    @Test
    fun should_drawFrame15_when_editIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithText("Edit").performClick()

        // Then
        compose.awaitText("Edit Push A")
        compose.onNodeWithText("Done").assertExists()
        compose.onNodeWithText("Drag a block by its handle or use the arrows. A superset moves as one.").assertExists()
        compose.onNodeWithContentDescription("Drag Bench press").assertExists()
        compose.onNodeWithContentDescription("Move Bench press up").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Move Bench press down").assertExists()
        compose.onNodeWithContentDescription("Remove Bench press").assertExists()
        compose.onNodeWithContentDescription("Remove set 1 of Bench press").assertExists()
        compose.onNodeWithContentDescription("Drag superset Cable fly and Triceps pushdown").assertExists()
        compose.onNodeWithContentDescription("Move superset up").assertExists()
        compose.onNodeWithContentDescription("Remove Triceps pushdown").assertExists()
        compose.onNodeWithContentDescription("Move Rowing machine down").performScrollTo().assertIsNotEnabled()
        // No footer while editing
        compose.onNodeWithText("Back to set 2 · Overhead press").assertDoesNotExist()
        compose.onNodeWithText("Complete session").assertDoesNotExist()
    }

    @Test
    fun should_moveABlockWithTheArrows_when_editing() {
        // Given
        show()
        compose.onNodeWithText("Edit").performClick()

        // When: the superset moves up as one
        compose.onNodeWithContentDescription("Move superset up").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .sortedBy { it.orderIndex }
                .map { it.customName } ==
                listOf("Bench press", "Cable fly", "Triceps pushdown", "Overhead press", "Plank", "Rowing machine")
        }
    }

    @Test
    fun should_dropABlockAtTheLine_when_draggedByItsHandle() {
        // Given
        show(session(bench, press, plank.copy(orderIndex = 2)))
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit Workout")

        // When: Plank dragged above the bench press
        compose.onNodeWithContentDescription("Drag Plank").performTouchInput {
            down(center)
            moveBy(
                androidx.compose.ui.geometry
                    .Offset(0f, -1500f),
            )
        }
        compose.onNodeWithTag(DROP_LINE).assertExists()
        compose.onNodeWithText("dragging").assertExists()
        compose.onNodeWithContentDescription("Drag Plank").performTouchInput { up() }

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .sortedBy { it.orderIndex }
                .map { it.customName } ==
                listOf("Plank", "Bench press", "Overhead press")
        }
    }

    @Test
    fun should_dropABlockAtTheLine_when_heldAwayFromTheHandle() {
        // Given
        show(session(bench, press, plank.copy(orderIndex = 2)))
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit Workout")
        val block = compose.onNodeWithText("Plank")

        // When
        block.performTouchInput {
            down(center)
        }
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithTag(DROP_LINE).assertExists()
        block.performTouchInput {
            moveBy(
                androidx.compose.ui.geometry
                    .Offset(0f, -1500f),
            )
            up()
        }

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .sortedBy { it.orderIndex }
                .map { it.customName } ==
                listOf("Plank", "Bench press", "Overhead press")
        }
    }

    @Test
    fun should_writeNothing_when_aBlockIsDroppedWhereItStarted() {
        // Given
        show(session(bench, press, plank.copy(orderIndex = 2)))
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit Workout")

        // When: the bench press nudged and let go in its own place
        compose.onNodeWithContentDescription("Drag Bench press").performTouchInput {
            down(center)
            moveBy(
                androidx.compose.ui.geometry
                    .Offset(0f, 10f),
            )
            up()
        }
        compose.waitForIdle()

        // Then
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_removeAndUndo_when_undoIsTappedInTime() {
        // Given
        show()
        compose.onNodeWithText("Edit").performClick()

        // When
        compose.onNodeWithContentDescription("Remove Rowing machine").performScrollTo().performClick()

        // Then: frame 15's snackbar
        compose.awaitText("Rowing machine removed")

        // When
        compose.onNodeWithText("Undo").performClick()

        // Then
        compose.await { rig.stored().exercises.size == 6 }
        compose.await { compose.onAllNodes(hasText("Rowing machine removed")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_dropTheUndo_when_sixSecondsPass() {
        // Given
        show()
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithContentDescription("Remove set 1 of Bench press").performClick()
        compose.awaitText("Set 1 of Bench press removed")

        // When
        compose.mainClock.advanceTimeBy(5_000)

        // Then: still there at five
        compose.onNodeWithText("Undo").assertExists()

        // When
        compose.mainClock.advanceTimeBy(1_500)

        // Then
        compose.await { rig.viewModel.undo == null }
        compose.onNodeWithText("Undo").assertDoesNotExist()
    }

    @Test
    fun should_leaveEditing_when_doneIsTapped() {
        // Given
        show()
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit Push A")

        // When
        compose.onNodeWithText("Done").performClick()

        // Then
        compose.awaitText("Back to set 2 · Overhead press")
        compose.onNodeWithText("Edit").assertExists()
    }

    @Test
    fun should_keepTheSessionNoteText_when_itsWriteEchoesBack() {
        // Given: a note typed
        show()
        compose.onNodeWithText("+ Session note").performClick()
        compose.onNodeWithText("Session note").performTextInput("Felt")
        compose.await { rig.stored().note == "Felt" }

        // When: a pull rewrites it
        rig.seed(rig.id, rig.stored().copy(note = "From the web"), version = 4)

        // Then: the field takes the pulled text
        compose.awaitText("From the web")

        // When: typing on
        compose.onNodeWithText("From the web").performTextReplacement("From the web, then more")

        // Then
        compose.await { rig.stored().note == "From the web, then more" }
    }

    @Test
    fun should_writeNothing_when_theSameDayIsConfirmed() {
        // Given
        show()

        // When
        compose
            .onNodeWithText(
                sessionDateLine("2026-11-14", "2026-11-14T15:00:00Z", ZoneId.systemDefault()),
            ).performClick()
        compose.onNodeWithText("OK").performClick()

        // Then
        compose.waitForIdle()
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_stopEditing_when_theSessionIsCompletedElsewhere() {
        // Given
        show()
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit Push A")

        // When: a pull brings it completed
        rig.seed(rig.id, rig.stored().copy(status = SessionStatus.COMPLETED), version = 4)

        // Then
        compose.await { compose.onAllNodes(hasText("Edit Push A")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("Remove Bench press").assertDoesNotExist()
    }
}
