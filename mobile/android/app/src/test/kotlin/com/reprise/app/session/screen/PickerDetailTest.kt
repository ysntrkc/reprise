package com.reprise.app.session.screen

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frames 16–17: the exercise picker (swap and add) and the detail sheet, over the real view model. */
@RunWith(RobolectricTestRunner::class)
class PickerDetailTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig

    @After
    fun tearDown() = rig.close()

    private val benchId = uuid(601)
    private val dumbbellId = uuid(602)
    private val machineId = uuid(603)
    private val pushUpId = uuid(604)
    private val arnoldId = uuid(605)
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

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
            note = "Shoulder blades back, feet planted.",
        )

    private fun show(
        draft: Session = session(bench, routineId = uuid(800)),
        pictures: Boolean = false,
    ) {
        rig = SessionRig(draft)
        rig.catalogue(
            benchId,
            """{"name":"Bench press","equipment":"barbell","level":"intermediate","primaryMuscles":["chest"],""" +
                """"secondaryMuscles":["shoulders","triceps"],"instructions":["Lie back on a flat bench.",""" +
                """"Lower the bar to your chest."]""" +
                (if (pictures) ""","imagePaths":["Bench_Press/0.jpg","Bench_Press/1.jpg"]""" else "") + "}",
        )
        rig.catalogue(
            dumbbellId,
            """{"name":"Dumbbell bench press","equipment":"dumbbell","primaryMuscles":["chest"]}""",
        )
        rig.catalogue(machineId, """{"name":"Chest press machine","equipment":"machine","primaryMuscles":["chest"]}""")
        rig.catalogue(pushUpId, """{"name":"Push-up","equipment":"body only","primaryMuscles":["chest"]}""")
        rig.catalogue(arnoldId, """{"name":"Arnold press","equipment":"dumbbell","primaryMuscles":["shoulders"]}""")
        compose.setContent {
            SessionScreen(
                rig.viewModel,
                onBack = {},
                loadExercisePicture = { _, _ -> Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) },
            )
        }
        compose.await {
            rig.viewModel.model.value
                ?.catalogue
                ?.size == 5
        }
    }

    @Test
    fun should_drawFrame16_when_swapIsTapped() {
        // Given
        show()
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithText("Swap").performClick()

        // Then: the note, the chips and the suggestions
        compose.awaitText("Swap Bench press")
        compose
            .onNodeWithText(
                "2 sets are logged. They stay under Bench press, and the 2 sets left move to the new exercise, without weights.",
            ).assertExists()
        compose.onNodeWithText("Search exercises").assertExists()
        compose.onNode(hasText("All") and selected).assertExists()
        compose.onNodeWithText("Barbell").assertExists()
        compose.onNodeWithText("SAME MUSCLES, OTHER EQUIPMENT").assertExists()
        compose.onNodeWithText("Dumbbell bench press").assertExists()
        compose.onNodeWithText("dumbbell · chest").assertExists()
        compose.onNodeWithText("ALL EXERCISES").assertExists()
        compose.onNodeWithText("No exercises match.").assertExists()
        compose.onNodeWithText("Close").assertExists()
    }

    @Test
    fun should_swapAndShowTheNewExercise_when_oneIsPicked() {
        // Given
        show()
        compose.onNodeWithText("Swap").performClick()
        compose.awaitText("Push-up")

        // When
        compose.onNodeWithText("Push-up").performClick()

        // Then: the two open sets move, the sheet closes
        compose.await { rig.stored().exercises.size == 2 }
        val swapped = rig.stored().exercises.first { it.exerciseId == pushUpId }
        assertEquals(2, swapped.sets.size)
        compose.await { compose.onAllNodes(hasText("Swap Bench press")).fetchSemanticsNodes().isEmpty() }
        compose.await {
            rig.viewModel.model.value
                ?.focus
                ?.exercise
                ?.id == swapped.id
        }
    }

    @Test
    fun should_searchByEquipmentAndName_when_chipsAndTextAreUsed() {
        // Given
        show()
        compose.onNodeWithText("Swap").performClick()
        compose.awaitText("Swap Bench press")

        // When
        compose.onNodeWithText("Dumbbell").performClick()

        // Then: every dumbbell lift, suggestions gone
        compose.awaitText("Arnold press")
        compose.onNodeWithText("SAME MUSCLES, OTHER EQUIPMENT").assertDoesNotExist()
        compose.onNodeWithText("Push-up").assertDoesNotExist()

        // When
        compose.onNodeWithText("All").performClick()
        compose.onNodeWithText("Search exercises").performTextInput("arn")

        // Then: the match, and the name on offer
        compose.awaitText("Add “arn” by name")
        compose.onNodeWithText("Arnold press").assertExists()
    }

    @Test
    fun should_addByName_when_nothingMatches() {
        // Given: adding from the list
        show()
        rig.viewModel.showList()
        compose.onNodeWithText("Add exercise").performScrollTo().performClick()
        compose.awaitText("Type a name or pick equipment")

        // When
        compose.onNodeWithText("Search exercises").performTextInput("Sled push")
        compose.awaitText("No exercises match.")
        compose.onNodeWithText("Add “Sled push” by name").performClick()

        // Then
        compose.await { rig.stored().exercises.any { it.customName == "Sled push" } }
    }

    @Test
    fun should_showRecentWithTheDay_when_addingWithNothingTyped() {
        // Given: the dumbbell press done in an earlier session
        show()
        rig.seed(
            uuid(900),
            session(
                exercise(7, 0, listOf(set(70, completed = true)), exerciseId = dumbbellId),
                status = SessionStatus.COMPLETED,
            ).copy(performedOn = "2026-11-11"),
        )
        rig.viewModel.showList()

        // When
        compose.onNodeWithText("Add exercise").performScrollTo().performClick()

        // Then
        compose.awaitText("RECENT")
        compose.onNodeWithText("Dumbbell bench press").assertExists()
        compose.onNodeWithContentDescription("last done 11 Nov").assertExists()
    }

    @Test
    fun should_countTheSessions_when_anExerciseWasDoneBefore() {
        // Given
        show()
        rig.seed(
            uuid(900),
            session(
                exercise(7, 0, listOf(set(70, completed = true)), exerciseId = machineId),
                status = SessionStatus.COMPLETED,
            ),
        )
        compose.onNodeWithText("Swap").performClick()

        // When / Then
        compose.awaitText("Done 1×")
    }

    @Test
    fun should_drawFrame17_when_theNameIsTapped() {
        // Given
        show(pictures = true)
        compose.awaitText("Bench press")

        // When
        compose.onNode(hasText("Bench press") and hasClickAction()).performClick()

        // Then
        compose.awaitText("intermediate")
        compose.onNodeWithText("barbell").assertExists()
        compose.onNodeWithContentDescription("Bench press, position 1").assertExists()
        compose.onNodeWithContentDescription("Bench press, position 2").assertExists()
        compose.onNodeWithText("Works chest · also shoulders, triceps").assertExists()
        compose.onNodeWithText("Cue for this exercise").assertExists()
        compose.onNodeWithText("Came from the routine. Changing it here changes this session only.").assertExists()
        compose.onNodeWithText("Logged as").assertExists()
        compose.onNode(hasText("Strength") and selected).assertExists()
        compose.onNodeWithText("How to").performScrollTo().assertExists()
        compose.onNodeWithText("Lie back on a flat bench.").assertExists()
        compose
            .onNodeWithText(
                "Pictures and the full catalogue page come with the Exercises tab in the next phase.",
            ).assertDoesNotExist()
    }

    @Test
    fun should_writeTheCueAndKind_when_changedInTheDetailSheet() {
        // Given
        show()
        compose.onNode(hasText("Bench press") and hasClickAction()).performClick()
        compose.awaitText("Cue for this exercise")

        // When
        compose
            .onNode(
                hasText("Shoulder blades back, feet planted.") and hasSetTextAction(),
            ).performTextReplacement("Brace")
        compose.onNodeWithText("Hold").performClick()

        // Then
        compose.await { rig.stored().exercises[0].kind == LoggingKind.HOLD }
        assertEquals("Brace", rig.stored().exercises[0].note)
    }

    @Test
    fun should_leaveOutTheRoutineLine_when_theSessionHasNoRoutine() {
        // Given
        show(session(bench))

        // When
        compose.onNode(hasText("Bench press") and hasClickAction()).performClick()

        // Then
        compose.awaitText("Cue for this exercise")
        compose
            .onNodeWithText(
                "Came from the routine. Changing it here changes this session only.",
            ).assertDoesNotExist()
    }

    @Test
    fun should_offerNoChange_when_theSessionIsCompletedAndACardIsTapped() {
        // Given: completed, so the card opens the detail
        show(session(bench, status = SessionStatus.COMPLETED))
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithText("Bench press").performClick()

        // Then
        compose.awaitText("intermediate")
        compose.onNodeWithText("Cardio").assertIsNotEnabled()
    }

    @Test
    fun should_showOnlyTheSessionsOwnFields_when_theExerciseIsACustomName() {
        // Given
        show(session(exercise(1, 0, listOf(set(10)), customName = "Sled push")))
        compose.awaitText("Sled push")

        // When
        compose.onNode(hasText("Sled push") and hasClickAction()).performClick()

        // Then
        compose.awaitText("Cue for this exercise")
        compose
            .onNodeWithText(
                "Pictures and the full catalogue page come with the Exercises tab in the next phase.",
            ).assertDoesNotExist()
        compose.onNodeWithText("How to").assertDoesNotExist()
    }
}
