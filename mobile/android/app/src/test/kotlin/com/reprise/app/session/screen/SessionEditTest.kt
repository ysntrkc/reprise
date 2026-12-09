package com.reprise.app.session.screen

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.reprise.app.auth.await
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RestTimer
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.WarmupRung
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** List, Edit, the picker and the detail sheet's writes: the PWA's `SessionPage`, without the screen. */
@RunWith(RobolectricTestRunner::class)
class SessionEditTest {
    // The await helper waits through a compose rule's idling; nothing is drawn.
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig

    @After
    fun tearDown() = rig.close()

    private val bench =
        exercise(
            1,
            0,
            listOf(set(10, 0, weightKg = 80.0, reps = 5, completed = true), set(11, 1, weightKg = 80.0, reps = 5)),
            customName = "Bench press",
        )
    private val row = exercise(2, 1, listOf(set(20, 0, weightKg = 60.0, reps = 8)), customName = "Row")
    private val plank = exercise(3, 2, listOf(set(30, 0)), customName = "Plank", kind = LoggingKind.HOLD)

    private fun open(vararg exercises: SessionExercise): SessionModel {
        rig = SessionRig(session(*exercises))
        compose.await { rig.viewModel.model.value != null }
        return rig.viewModel.model.value!!
    }

    private fun model() = rig.viewModel.model.value!!

    private fun awaitModel(check: (SessionModel) -> Boolean) =
        compose.await {
            rig.viewModel.model.value
                ?.let(check) ==
                true
        }

    private fun storedNames() =
        rig
            .stored()
            .exercises
            .sortedBy { it.orderIndex }
            .map { it.customName }

    @Test
    fun should_removeAnExerciseAndPutItBack_when_undoIsTapped() {
        // Given
        open(bench, row, plank)

        // When
        rig.viewModel.removeExercise(row.id, "Row")

        // Then: gone, and on offer to undo
        compose.await { storedNames() == listOf("Bench press", "Plank") }
        compose.await { rig.viewModel.undo?.label == "Row" }

        // When
        rig.viewModel.restore()

        // Then: back where it was, nothing left to undo
        compose.await { storedNames() == listOf("Bench press", "Row", "Plank") }
        assertNull(rig.viewModel.undo)
    }

    @Test
    fun should_moveToTheExerciseInItsPlace_when_theCurrentOneIsRemoved() {
        // Given: the first exercise is done, so the default current would be the second
        val done = exercise(4, 0, listOf(set(40, 0, reps = 5, completed = true)), customName = "Done")
        val second = exercise(5, 1, listOf(set(50, 0)), customName = "Second")
        val third = exercise(6, 2, listOf(set(60, 0)), customName = "Third")
        val fourth = exercise(7, 3, listOf(set(70, 0)), customName = "Fourth")
        val fifth = exercise(8, 4, listOf(set(80, 0)), customName = "Fifth")
        open(done, second, third, fourth, fifth)
        rig.viewModel.focus(third.id)
        awaitModel { it.currentIndex == 2 }

        // When
        rig.viewModel.removeExercise(third.id, "Third")

        // Then: the one now in its place
        awaitModel { it.exercises.size == 4 }
        assertEquals(fourth.id, model().focus!!.exercise.id)

        // When: the last is current and removed
        rig.viewModel.focus(fifth.id)
        awaitModel { it.currentIndex == 3 }
        rig.viewModel.removeExercise(fifth.id, "Fifth")

        // Then: the one before it
        awaitModel { it.exercises.size == 3 }
        assertEquals(fourth.id, model().focus!!.exercise.id)
    }

    @Test
    fun should_bringTheCurrentExerciseBack_when_aRemovalIsUndone() {
        // Given
        open(bench, row)
        rig.viewModel.removeExercise(bench.id, "Bench press")
        awaitModel { it.exercises.size == 1 }

        // When
        rig.viewModel.restore()

        // Then
        awaitModel { it.exercises.size == 2 }
        assertEquals(bench.id, model().focus!!.exercise.id)
    }

    @Test
    fun should_removeASetAndRenumber_when_askedAndUndoIt() {
        // Given
        open(bench)

        // When
        rig.viewModel.removeSet(bench.id, bench.sets[0].id, "Set 1 of Bench press")

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets
                .map { it.id } == listOf(bench.sets[1].id)
        }
        assertEquals(
            0,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .setIndex,
        )
        compose.await { rig.viewModel.undo?.label == "Set 1 of Bench press" }
    }

    @Test
    fun should_dropTheUndo_when_anotherEditIsMade() {
        // Given
        open(bench, row)
        rig.viewModel.removeExercise(row.id, "Row")
        compose.await { rig.viewModel.undo != null }

        // When
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 4) }

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .reps == 4
        }
        assertNull(rig.viewModel.undo)
    }

    @Test
    fun should_dropTheUndoAndSaySo_when_theSessionChangesUnderIt() {
        // Given
        open(bench, row)
        rig.viewModel.removeExercise(row.id, "Row")
        compose.await { rig.viewModel.undo != null }

        // When: a pull brings a newer version
        rig.seed(rig.id, rig.stored(), version = 4)

        // Then
        compose.await { rig.viewModel.undo == null }
        assertEquals(UNDO_CHANGED, rig.viewModel.note)
    }

    @Test
    fun should_dropTheUndo_when_itTimesOut() {
        // Given
        open(bench, row)
        rig.viewModel.removeExercise(row.id, "Row")
        compose.await { rig.viewModel.undo != null }

        // When
        rig.viewModel.dropUndo()

        // Then: nothing said, nothing to undo
        assertNull(rig.viewModel.undo)
        assertNull(rig.viewModel.note)
    }

    @Test
    fun should_offerNoUndo_when_theRemovalIsRefused() {
        // Given
        open(bench, row)
        rig.writeFails = IllegalStateException("No")

        // When
        rig.viewModel.removeExercise(row.id, "Row")

        // Then
        compose.await { rig.viewModel.error == "No" }
        assertNull(rig.viewModel.undo)
    }

    @Test
    fun should_moveABlock_when_moved() {
        // Given
        open(bench, row, plank)

        // When
        rig.viewModel.moveBlock(2, 0)

        // Then
        compose.await { storedNames() == listOf("Plank", "Bench press", "Row") }
    }

    @Test
    fun should_addAnExerciseAndFocusIt_when_oneIsPicked() {
        // Given: on the list
        open(bench)
        rig.viewModel.showList()

        // When
        rig.viewModel.pick(ExerciseChoice.Catalogue(uuid(600), "Lat pulldown", LoggingKind.STRENGTH), swapping = null)

        // Then
        compose.await { rig.stored().exercises.size == 2 }
        val added = rig.stored().exercises.first { it.exerciseId == uuid(600) }
        awaitModel { it.focus?.exercise?.id == added.id }
        assertEquals(SessionView.FOCUS, rig.viewModel.view)
    }

    @Test
    fun should_keepTheLoggedSetsUnderTheOldExercise_when_swapped() {
        // Given
        open(bench, row)

        // When
        rig.viewModel.pick(ExerciseChoice.Custom("Incline press"), swapping = bench.id)

        // Then: the logged set stays, the open one moves without its weight
        compose.await { rig.stored().exercises.size == 3 }
        val stored = rig.stored().exercises.sortedBy { it.orderIndex }
        assertEquals(listOf("Bench press", "Incline press", "Row"), stored.map { it.customName })
        assertEquals(listOf(true), stored[0].sets.map { it.completed })
        assertNull(stored[1].sets.single().weightKg)
        awaitModel { it.focus?.exercise?.id == stored[1].id }
    }

    @Test
    fun should_defaultToPerHand_when_addingTheFirstDumbbellSet() {
        // Given
        val dumbbell = exercise(4, 0, emptyList(), exerciseId = uuid(601))
        open(dumbbell)
        rig.exercise(uuid(601), "Dumbbell press", "dumbbell")
        awaitModel { it.focus?.equipment == "dumbbell" }

        // When
        rig.viewModel.addSet(dumbbell.id)

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .single()
                .sets.size == 1
        }
        assertTrue(
            rig
                .stored()
                .exercises
                .single()
                .sets
                .single()
                .perSide,
        )

        // When a total is chosen and copied
        val first =
            rig
                .stored()
                .exercises
                .single()
                .sets
                .single()
        rig.viewModel.changeSet(dumbbell.id, first.id) { it.copy(perSide = false) }
        compose.await {
            !rig
                .stored()
                .exercises
                .single()
                .sets
                .single()
                .perSide
        }
        rig.viewModel.addSet(dumbbell.id)

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .single()
                .sets.size == 2
        }
        assertFalse(
            rig
                .stored()
                .exercises
                .single()
                .sets
                .last()
                .perSide,
        )
    }

    @Test
    fun should_defaultToPerHand_when_addingDumbbellWarmupsWithoutASource() {
        // Given
        val dumbbell = exercise(4, 0, emptyList(), exerciseId = uuid(601))
        open(dumbbell)
        rig.exercise(uuid(601), "Dumbbell press", "dumbbell")
        awaitModel { it.focus?.equipment == "dumbbell" }

        // When
        rig.viewModel.addWarmups(dumbbell.id, listOf(WarmupRung(10.0, 5)))

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .single()
                .sets.size == 1
        }
        assertTrue(
            rig
                .stored()
                .exercises
                .single()
                .sets
                .single()
                .perSide,
        )
    }

    @Test
    fun should_defaultOnlyTheMovedSetsToPerHand_when_swappingToDumbbells() {
        // Given
        val dumbbellId = uuid(601)
        open(bench)
        rig.exercise(dumbbellId, "Dumbbell press", "dumbbell")
        awaitModel { dumbbellId in it.catalogue }

        // When
        rig.viewModel.pick(
            ExerciseChoice.Catalogue(dumbbellId, "Dumbbell press", LoggingKind.STRENGTH),
            swapping = bench.id,
        )

        // Then
        compose.await { rig.stored().exercises.size == 2 }
        val exercises = rig.stored().exercises
        assertEquals(bench.sets.first(), exercises.first { it.id == bench.id }.sets.single())
        assertTrue(
            exercises
                .first { it.exerciseId == dumbbellId }
                .sets
                .single()
                .perSide,
        )
    }

    @Test
    fun should_changeHowItIsLogged_when_aKindIsChosen() {
        // Given: per-set reps belong to strength alone
        open(bench.copy(targetSetReps = listOf("5", "5")))

        // When
        rig.viewModel.setKind(bench.id, LoggingKind.CARDIO)

        // Then
        compose.await { rig.stored().exercises[0].kind == LoggingKind.CARDIO }
        assertNull(rig.stored().exercises[0].targetSetReps)

        // When: back to strength keeps nothing to restore
        rig.viewModel.setKind(bench.id, LoggingKind.STRENGTH)
        compose.await { rig.stored().exercises[0].kind == LoggingKind.STRENGTH }
        assertNull(rig.stored().exercises[0].targetSetReps)
    }

    @Test
    fun should_keepPerSetReps_when_strengthIsChosenAgain() {
        // Given
        open(bench.copy(targetSetReps = listOf("5", "5")))

        // When
        rig.viewModel.setKind(bench.id, LoggingKind.STRENGTH)

        // Then
        compose.await { rig.updates == 1 }
        compose.await { rig.viewModel.saving.not() }
        assertEquals(listOf("5", "5"), rig.stored().exercises[0].targetSetReps)
    }

    @Test
    fun should_writeTheCueForThisSessionOnly_when_typed() {
        // Given
        open(bench.copy(note = "Feet planted"))

        // When
        rig.viewModel.setCue(bench.id, "Shoulder blades back")

        // Then
        compose.await { rig.stored().exercises[0].note == "Shoulder blades back" }

        // When: cleared
        rig.viewModel.setCue(bench.id, "")

        // Then
        compose.await { rig.stored().exercises[0].note == null }
    }

    @Test
    fun should_writeTheDatePlaceAndNote_when_changed() {
        // Given
        open(bench)

        // When
        rig.viewModel.setDate("2026-11-13")
        rig.viewModel.setPlace(uuid(700))
        rig.viewModel.setSessionNote("Felt strong")

        // Then: each edit builds on the last
        compose.await { rig.stored().note == "Felt strong" }
        assertEquals("2026-11-13", rig.stored().performedOn)
        assertEquals(uuid(700), rig.stored().placeId)

        // When
        rig.viewModel.setPlace(null)
        rig.viewModel.setSessionNote("")

        // Then
        compose.await { rig.stored().note == null }
        assertNull(rig.stored().placeId)
    }

    @Test
    fun should_nameTheRoutineAndOfferActivePlaces_when_shown() {
        // Given: a routine, an active place and the session's own, since archived
        rig = SessionRig(session(bench, routineId = uuid(800), placeId = uuid(701)))
        rig.routine(uuid(800), """{"name":"Push A","exercises":[]}""")
        rig.place(uuid(700), """{"name":"Gym","archived":false,"mode":"INFERRED"}""")
        rig.place(uuid(701), """{"name":"Old gym","archived":true,"mode":"INFERRED"}""")
        rig.place(uuid(702), """{"name":"Garage","archived":true,"mode":"INFERRED"}""")

        // When
        awaitModel { it.placeOptions.size == 2 && it.title == "Push A" }

        // Then: an archived place stays on offer only while chosen
        assertEquals(
            listOf(PlaceOption(uuid(700), "Gym"), PlaceOption(uuid(701), "Old gym (archived)")),
            model().placeOptions,
        )
        assertEquals("Old gym", model().placeName)
        assertTrue(model().fromRoutine)
    }

    @Test
    fun should_callItAWorkout_when_noRoutineNamesIt() {
        // Given / When
        val model = open(bench)

        // Then
        assertEquals("Workout", model.title)
        assertFalse(model.fromRoutine)
        assertNull(model.placeName)
        assertEquals(emptyList<PlaceOption>(), model.placeOptions)
    }

    @Test
    fun should_completeAndEndTheRest_when_completeIsTapped() {
        // Given: a rest running, the effort already given
        rig = SessionRig(session(bench).copy(perceivedEffort = 7))
        runBlocking { rig.prefs.setRestTimer(RestTimer(rig.id, rig.now.toEpochMilliseconds() + 60_000, null, 60_000)) }
        awaitModel { it.rest != null }

        // When
        rig.viewModel.complete()

        // Then
        compose.await { rig.stored().status == SessionStatus.COMPLETED }
        assertEquals(7, rig.stored().perceivedEffort)
        compose.await { rig.restTimer() == null }
        awaitModel { it.readOnly }
    }

    @Test
    fun should_completeAfterTheEditsInFlight_when_completeIsTappedEarly() {
        // Given: an edit held in flight
        open(bench)
        rig.writeGate = kotlinx.coroutines.CompletableDeferred()
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 3) }
        compose.await { rig.updates == 1 }

        // When
        rig.viewModel.complete()
        rig.writeGate!!.complete(Unit)

        // Then: the edit lands first, and the completion keeps it
        compose.await { rig.stored().status == SessionStatus.COMPLETED }
        assertEquals(
            3,
            rig
                .stored()
                .exercises[0]
                .sets[1]
                .reps,
        )
    }

    @Test
    fun should_sayWhy_when_completingIsRefused() {
        // Given
        open(bench)
        rig.writeFails = IllegalStateException("Refused")

        // When
        rig.viewModel.complete()

        // Then
        compose.await { rig.viewModel.error == "Refused" }
        assertEquals(SessionStatus.DRAFT, rig.stored().status)
    }

    @Test
    fun should_deleteAndLeave_when_deleteIsConfirmed() {
        // Given
        rig = SessionRig(session(bench))
        runBlocking { rig.prefs.setRestTimer(RestTimer(rig.id, rig.now.toEpochMilliseconds() + 60_000, null, 60_000)) }
        awaitModel { it.rest != null }
        var left = false

        // When
        rig.viewModel.delete { left = true }

        // Then
        compose.await { left }
        assertNull(rig.storedOrNull())
        assertNull(rig.restTimer())
    }

    @Test
    fun should_stayAndSayWhy_when_deletingFails() {
        // Given
        open(bench)
        rig.writeFails = IllegalStateException("Offline store full")
        var left = false

        // When
        rig.viewModel.delete { left = true }

        // Then
        compose.await { rig.viewModel.error == "Offline store full" }
        assertFalse(left)
    }

    @Test
    fun should_sayCouldNotComplete_when_theFailureHasNoMessage() {
        // Given
        open(bench)
        rig.writeFails = IllegalStateException()

        // When
        rig.viewModel.complete()

        // Then
        compose.await { rig.viewModel.error == "Could not complete session" }
    }

    @Test
    fun should_sayCouldNotDelete_when_theFailureHasNoMessage() {
        // Given
        open(bench)
        rig.writeFails = IllegalStateException()

        // When
        rig.viewModel.delete {}

        // Then
        compose.await { rig.viewModel.error == "Could not delete session" }
    }

    @Test
    fun should_leaveAnotherSessionsRest_when_completedOrDeleted() {
        // Given: a rest from another session
        rig = SessionRig(session(bench))
        val elsewhere = RestTimer(uuid(999), rig.now.toEpochMilliseconds() + 60_000, null, 60_000)
        runBlocking { rig.prefs.setRestTimer(elsewhere) }
        compose.await { rig.viewModel.model.value != null }
        var left = false

        // When: the delete queues behind the completion, so it settles after the completion's rest step
        rig.viewModel.complete()
        rig.viewModel.delete { left = true }
        compose.await { left }

        // Then
        assertEquals(elsewhere, rig.restTimer())
    }

    @Test
    fun should_deleteAfterTheEditsInFlight_when_deleteIsTappedEarly() {
        // Given: an edit held in flight
        open(bench)
        rig.writeGate = kotlinx.coroutines.CompletableDeferred()
        rig.viewModel.changeSet(bench.id, bench.sets[1].id) { it.copy(reps = 3) }
        compose.await { rig.updates == 1 }
        var left = false

        // When
        rig.viewModel.delete { left = true }
        val early = runCatching { compose.waitUntil(500) { left } }.isSuccess
        rig.writeGate!!.complete(Unit)

        // Then: the delete waited for the edit, which landed rather than failing on a deleted row
        compose.await { left && !rig.viewModel.saving }
        assertFalse(early)
        assertNull(rig.viewModel.error)
        assertNull(rig.storedOrNull())
    }
}
