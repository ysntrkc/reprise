package com.reprise.app.routine

import androidx.lifecycle.SavedStateHandle
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.LoggingKind
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoutineEditorViewModelTest {
    private val rig = RoutineEditorRig()

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_saveAtTheVersionThatFilledTheEditor_when_aPullLandsMidEdit() {
        // Given
        rig.seed(RoutineDraft("Pull A"), version = 2)
        val editor = rig.editor()
        awaitEditor { editor.draft?.name == "Pull A" }
        editor.setName("Mine")
        rig.seed(RoutineDraft("Pulled"), version = 3)
        val reopened = rig.editor()
        awaitEditor { reopened.draft?.name == "Pulled" }

        // When
        editor.save()
        awaitEditor { editor.savedId != null }

        // Then
        val pending = runBlocking { rig.outbox.pendingFor("ROUTINE", ROUTINE) }!!
        assertEquals(2, pending.baseVersion)
        assertEquals("Mine", editor.draft?.name)
        assertEquals("\"Mine\"", pending.payload!!.jsonObject["name"].toString())
    }

    @Test
    fun should_fillOnce_when_theRoutineArrivesAfterTheEditorOpens() {
        // Given
        val editor = rig.editor()
        awaitEditor { editor.loadError == "Routine not found." }

        // When
        rig.seed(RoutineDraft("Arrived"), version = 3)
        awaitEditor { editor.draft?.name == "Arrived" }

        // Then
        assertNull(editor.loadError)
        assertEquals(3, editor.basedOnVersion)
    }

    @Test
    fun should_leaveBodyweightAbsentUnlessTouched_when_savingPickedExercises() {
        // Given
        val editor = rig.editor(id = null)
        awaitEditor { editor.draft != null }
        editor.setName("Pull A")
        val choice = ExerciseChoice.Catalogue(EXERCISE, "Pull-up", LoggingKind.STRENGTH)
        editor.addExercise(choice)
        editor.addExercise(choice)
        val touched =
            editor.draft!!
                .exercises
                .last()
                .id

        // When
        editor.setBodyweight(touched, true)
        editor.setBodyweight(touched, false)
        editor.save()
        awaitEditor { editor.savedId != null }

        // Then
        val pending = runBlocking { rig.outbox.pendingFor("ROUTINE", ROUTINE) }!!
        val entries =
            pending.payload!!
                .jsonObject
                .getValue("exercises")
                .jsonArray
        assertNull(entries.first().jsonObject["bodyweight"])
        assertEquals("false", entries.last().jsonObject["bodyweight"].toString())
        assertNull(pending.baseVersion)
    }

    @Test
    fun should_clearWeightAndPerSetArrays_when_leavingStrength() {
        // Given
        val mixed = lift(missing = true).copy(targetWeightKg = 100.0)
        rig.seed(RoutineDraft("Pull A", exercises = listOf(mixed)))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // When
        editor.setKind(mixed.id, LoggingKind.HOLD)

        // Then
        val timed = editor.draft!!.exercises.single()
        assertEquals(LoggingKind.HOLD, timed.kind)
        assertNull(timed.targetWeightKg)
        assertNull(timed.targetSetReps)
        assertNull(timed.targetSetWeightsKg)
    }

    @Test
    fun should_openTheOffendingEntryAndRefuseSave_when_someRepsAreMissing() {
        // Given
        rig.seed(RoutineDraft("Pull A", exercises = listOf(lift(missing = true))))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // When
        editor.save()

        // Then
        assertEquals(setOf("lift"), editor.openEntries)
        assertEquals("Not saved: some sets have no reps.", editor.error)
        assertNull(runBlocking { rig.outbox.pendingFor("ROUTINE", ROUTINE) })
    }

    @Test
    fun should_keepDraftAndShowTheWebRefusal_when_sanitisingFails() {
        // Given
        rig.seed(RoutineDraft("Pull A", placeId = "invalid"))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }
        editor.setName("My draft")

        // When
        editor.save()
        awaitEditor { editor.error != null }

        // Then
        assertEquals("Not a place id: invalid", editor.error)
        assertEquals("My draft", editor.draft?.name)
        assertNotNull(runBlocking { rig.drafts.read(ROUTINE) })
        assertNull(runBlocking { rig.outbox.pendingFor("ROUTINE", ROUTINE) })
    }

    @Test
    fun should_explainTheRefusalAndKeepTheDraft_when_theRoutineWasDeleted() {
        // Given
        rig.seed(RoutineDraft("Pull A"))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }
        editor.setName("My draft")
        rig.deleteRoutine()

        // When
        editor.save()
        awaitEditor { editor.error != null }

        // Then
        assertEquals("This routine was deleted. Your changes cannot be saved to it.", editor.error)
        assertEquals("My draft", editor.draft?.name)
        assertEquals("My draft", runBlocking { rig.drafts.read(ROUTINE) }?.values?.name)
        assertNull(rig.stored(ROUTINE))
        assertNull(rig.pending())
    }

    @Test
    fun should_leave_when_writingTheDraftFails() {
        // Given
        rig.seed(RoutineDraft("Pull A"))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }
        rig.draftWritesFail = true
        editor.setName("My draft")
        awaitEditor { editor.draftError != null }
        var left = false

        // When
        editor.leave { left = true }
        awaitEditor { !editor.busy }

        // Then
        assertTrue("Back should navigate despite the draft warning", left)
        assertNotNull(editor.draftError)
        assertEquals("My draft", editor.draft?.name)
    }

    @Test
    fun should_leave_when_discardCannotClearTheDraft() {
        // Given
        rig.seed(RoutineDraft("Pull A"))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }
        editor.setName("My draft")
        awaitEditor { runBlocking { rig.drafts.read(ROUTINE) }?.values?.name == "My draft" }
        rig.draftWritesFail = true
        var left = false

        // When
        editor.discardDraft { left = true }
        awaitEditor { !editor.busy }

        // Then
        assertTrue("Discard should navigate despite the draft warning", left)
        assertNotNull(editor.draftError)
        assertEquals("My draft", runBlocking { rig.drafts.read(ROUTINE) }?.values?.name)
    }

    @Test
    fun should_writeAndClearTheDeviceDraft_when_saveFollowsEdits() {
        // Given
        rig.seed(RoutineDraft("Pull A"))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // When
        editor.setName("Local")
        awaitEditor { runBlocking { rig.drafts.read(ROUTINE) }?.values?.name == "Local" }

        // Then
        assertEquals(2, runBlocking { rig.drafts.read(ROUTINE) }?.basedOnVersion)
        assertTrue(editor.dirty)
        editor.setName("Final")
        editor.save()
        awaitEditor { editor.savedId != null }
        assertNull(runBlocking { rig.drafts.read(ROUTINE) })
        assertFalse(editor.dirty)
    }

    @Test
    fun should_offerTheSameDraftForRestore_when_reopenedAfterAPull() {
        // Given
        rig.seed(RoutineDraft("Pull A"), version = 2)
        runBlocking { rig.drafts.write(ROUTINE, RoutineDraft("Unsaved"), 1) }

        // When
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // Then
        assertEquals("Pull A", editor.draft?.name)
        assertEquals(StoredRoutineDraft(RoutineDraft("Unsaved"), 1), editor.pendingDraft)
    }

    @Test
    fun should_managePerSetTargets_when_editingAndResizingRows() {
        // Given
        rig.seed(RoutineDraft("Pull A", exercises = listOf(lift().copy(targetReps = null, targetWeightKg = null))))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // When: committing a rep in an empty column fills all three rows
        editor.setReps("lift", 1, "6–8")
        editor.setWeight("lift", 0, "1.0049", WeightUnit.KG)

        // Then
        val uniform = editor.draft!!.exercises.single()
        assertEquals("6–8", uniform.targetReps)
        assertEquals(1.0, uniform.targetWeightKg)
        assertNull(uniform.targetSetReps)

        // When: subsequent cells only change their own row, and adding a set repeats the last row
        editor.setReps("lift", 2, "10")
        editor.setWeight("lift", 2, "2,50", WeightUnit.KG)
        editor.removeSet("lift", 0)
        editor.addSet("lift")

        // Then
        val varied = editor.draft!!.exercises.single()
        assertEquals(3.0, varied.targetSets)
        assertEquals(listOf("6–8", "10", "10"), varied.targetSetReps)
        assertEquals(listOf(1.0, 2.50, 2.50), varied.targetSetWeightsKg)
    }

    @Test
    fun should_linkAndUnlinkTheNeighbours_when_theGapIsTapped() {
        // Given
        val press = lift().copy(id = "press", customName = "Press", orderIndex = 1)
        rig.seed(RoutineDraft("Pull A", exercises = listOf(lift(), press)))
        val editor = rig.editor()
        awaitEditor { editor.draft != null }

        // When / Then
        editor.toggleSuperset(0)
        val linked = editor.draft!!.exercises.map { it.supersetGroup }
        assertNotNull(linked.first())
        assertEquals(linked.first(), linked.last())
        editor.toggleSuperset(0)
        assertEquals(listOf(null, null), editor.draft!!.exercises.map { it.supersetGroup })
    }

    @Test
    fun should_returnTheNoticeOnce_when_theDestinationIsRecreated() {
        // Given
        val savedState = SavedStateHandle()

        // When / Then
        val editor = rig.editor(day = "2026-11-16", updated = true, state = savedState)
        assertEquals(
            "Updated from your session on Mon 16 Nov. Check the targets, then use it from Train.",
            editor.takeNotice(),
        )
        assertNull(editor.takeNotice())
        assertNull(rig.editor(day = "2026-11-16", updated = true, state = savedState).takeNotice())
    }
}
