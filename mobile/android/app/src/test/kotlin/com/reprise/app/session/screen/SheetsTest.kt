package com.reprise.app.session.screen

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frames 08–10: the weight sheet, the set sheet and the warm-up preview, over the real view model. */
@RunWith(RobolectricTestRunner::class)
class SheetsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var rig: SessionRig

    @After
    fun tearDown() = rig.close()

    private val gym = uuid(700)
    private val benchId = uuid(601)

    private fun bench(vararg sets: com.reprise.core.session.ExerciseSet) =
        exercise(1, 0, sets.toList(), exerciseId = benchId, targetSets = 4, targetReps = 5)

    private val logging =
        bench(
            set(10, 0, weightKg = 82.5, reps = 5, completed = true),
            set(11, 1, weightKg = 82.5, reps = 5, completed = true),
            set(12, 2, weightKg = 82.5, reps = 5),
            set(13, 3, weightKg = 82.5, reps = 5),
        )

    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    private fun show(
        exercise: com.reprise.core.session.SessionExercise = logging,
        placeId: String? = gym,
    ) {
        rig = SessionRig(session(exercise, placeId = placeId))
        rig.exercise(benchId, "Bench press", "barbell")
        rig.place(
            gym,
            """{"name":"Gym","mode":"DESCRIBED","equipment":[{"kind":"BARBELL","mode":"COUNT","baseKg":20,""" +
                """"implementCount":1,"plates":[{"sizeKg":25,"count":8},{"sizeKg":20,"count":4},""" +
                """{"sizeKg":5,"count":12},{"sizeKg":2.5,"count":4},{"sizeKg":1.25,"count":2}]}]}""",
        )
        // Three earlier sessions here: the floor before chips are offered.
        listOf(77.5, 80.0, 82.5).forEachIndexed { i, kg ->
            rig.seed(
                uuid(800 + i),
                session(
                    bench(set(810 + i, 0, weightKg = kg, reps = 5, completed = true)),
                    status = com.reprise.core.session.SessionStatus.COMPLETED,
                    placeId = gym,
                ),
            )
        }
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.await { rig.viewModel.model.value != null }
    }

    private fun openWeight() {
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Weight: 82.5 kg").performClick()
        compose.awaitText("WEIGHT · BENCH PRESS · SET 3")
    }

    private fun weightField() = compose.onNode(hasSetTextAction() and hasContentDescription("Weight in kilograms"))

    @Test
    fun should_drawFrame08_when_theLiveWeightIsTapped() {
        // Given
        show()

        // When
        openWeight()

        // Then: the readout, the chips in their states, the loader
        weightField().assertExists()
        compose.onNodeWithText("Type anything. A weight is never blocked for not being on file.").assertExists()
        compose.onNodeWithContentDescription("77.5 kg").assertExists()
        compose.onNodeWithContentDescription("80 kg").assertExists()
        compose.onNode(hasContentDescription("82.5 kg") and selected).assertExists()
        compose.onNode(hasContentDescription("80 kg") and selected).assertDoesNotExist()
        compose.onNodeWithContentDescription("85 kg").assertExists()
        compose
            .onNodeWithText(
                "Long-press a weight the gym is missing today to hide it for this session.",
            ).assertExists()
        compose.onNodeWithText("Load the bar").performScrollTo()
        compose.onNodeWithText("20 kg bar").assertExists()
        compose.onNodeWithText("31.25 kg per side, heaviest at the collar").assertExists()
        compose.onNodeWithText("Tap a plate on the bar to take its pair off. Left at Gym:").assertExists()
        compose.onNodeWithContentDescription("Add a pair of 25 kg plates, 3 left").assertExists()
        compose.onNodeWithText("Use 82.5 kg").assertExists()
    }

    @Test
    fun should_logTheChosenWeight_when_aChipIsUsed() {
        // Given
        show()
        openWeight()

        // When
        compose.onNodeWithContentDescription("80 kg").performClick()
        compose.onNodeWithText("Use 80 kg").performClick()

        // Then: the draft carries it and the sheet is gone; the set is not logged by choosing
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .weightKg == 80.0
        }
        assertEquals(
            false,
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .completed,
        )
        compose.awaitText("Log set 3")
        compose.onNodeWithText("Use 80 kg").assertDoesNotExist()
    }

    @Test
    fun should_keepTheSet_when_theSheetIsCancelled() {
        // Given
        show()
        openWeight()

        // When
        weightField().performTextReplacement("85")
        compose.awaitText("Use 85 kg")
        compose.onNodeWithText("Cancel").performClick()

        // Then
        compose.awaitText("Log set 3")
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_clearTheWeight_when_theReadoutIsEmptied() {
        // Given
        show()
        openWeight()

        // When
        weightField().performTextReplacement("")
        compose.onNodeWithText("Clear weight").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .weightKg == null
        }
    }

    @Test
    fun should_hideAndShowAgain_when_aChipIsHeldDown() {
        // Given
        show()
        openWeight()

        // When
        compose.onNodeWithContentDescription("77.5 kg").performTouchInput { longClick() }

        // Then: hidden for this session only, and listed
        compose.awaitText("Hidden today: 77.5 kg ·")
        compose.onNodeWithContentDescription("77.5 kg").assertDoesNotExist()
        assertEquals(listOf(77.5), runBlocking { rig.prefs.missingToday(rig.id).first() })
        assertEquals(0, rig.updates)

        // When
        compose.onNodeWithText("Show again").performClick()

        // Then
        compose.await { compose.onAllNodes(hasContentDescription("77.5 kg")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(emptyList<Double>(), runBlocking { rig.prefs.missingToday(rig.id).first() })
    }

    @Test
    fun should_loadAndStripPairs_when_platesAreTapped() {
        // Given: 82.5 kg takes the only 1.25 pair
        show()
        openWeight()
        compose
            .onNodeWithContentDescription(
                "Add a pair of 1.25 kg plates, 0 left",
            ).performScrollTo()
            .assertIsNotEnabled()

        // When: a pair of 2.5 on
        compose.onNodeWithContentDescription("Add a pair of 2.5 kg plates, 2 left").performClick()

        // Then
        compose.awaitText("Use 87.5 kg")

        // When
        compose.onNodeWithContentDescription("Strip a 25 kg plate").performClick()

        // Then
        compose.awaitText("Use 37.5 kg")
    }

    @Test
    fun should_sayWhatIsShort_when_noPlateMakesTheLoad() {
        // Given
        show()
        openWeight()

        // When
        weightField().performTextReplacement("83")

        // Then: never rounded away
        compose.await {
            compose
                .onAllNodes(hasText("short. No plate here makes it up, so the bar holds 82.5 kg.", substring = true))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun should_offerNoLoader_when_theSetIsBodyweight() {
        // Given: no place, so the standard tray, but bodyweight sets carry no bar
        show(
            exercise(1, 0, listOf(set(12, 0, weightKg = 10.0, reps = 8)), exerciseId = benchId, bodyweight = true),
            placeId = null,
        )

        // When
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Added weight: +10 kg").performClick()
        compose.awaitText("WEIGHT · BENCH PRESS · SET 1")

        // Then
        compose.onNodeWithText("Load the bar").assertDoesNotExist()
    }

    @Test
    fun should_offerTheStandardTray_when_noPlaceDescribesOne() {
        // Given: no place; the bar alone
        show(bench(set(12, 0, weightKg = 20.0, reps = 5)), placeId = null)
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Weight: 20 kg").performClick()

        // Then
        compose.awaitText("Just the bar.")
        compose.onNodeWithText("Tap a plate to add it to the bar. Tap a loaded plate to strip it.").assertExists()
        compose.onNodeWithContentDescription("Add a pair of 25 kg plates").assertExists()

        // When: nothing on the bar at all
        weightField().performTextReplacement("0")

        // Then
        compose.await { compose.onAllNodes(hasText("Load the bar")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_refuseAPair_when_itWouldPassTheSessionLimit() {
        // Given
        show(bench(set(12, 0, weightKg = 9990.0, reps = 1)), placeId = null)
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithContentDescription("Weight: 9990 kg").performClick()

        // Then
        compose.awaitText("A pair that would put the bar over the 9999.99 kg session limit is disabled.")
        compose.onNodeWithContentDescription("Add a pair of 25 kg plates").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Add a pair of 1.25 kg plates").assertIsEnabled()
    }

    @Test
    fun should_drawNoBar_when_theRackIsADumbbellPair() {
        // Given
        rig = SessionRig(session(bench(set(12, 0, weightKg = 20.0, reps = 8)), placeId = gym))
        rig.exercise(benchId, "Bench press", "dumbbell")
        rig.place(
            gym,
            """{"name":"Gym","mode":"DESCRIBED","equipment":[{"kind":"LOADABLE_DUMBBELL","mode":"COUNT","baseKg":2,""" +
                """"implementCount":2,"plates":[{"sizeKg":2,"count":8}]}]}""",
        )
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithContentDescription("Weight: 20 kg total").performClick()
        compose.awaitText("WEIGHT · BENCH PRESS · SET 1")

        // Then
        compose.onNodeWithText("Load the bar").assertDoesNotExist()
    }

    @Test
    fun should_drawNoBar_when_thePlaceHasTwoBarbells() {
        // Given: two barbell entries, so neither is a guess worth drawing
        rig = SessionRig(session(logging, placeId = gym))
        rig.exercise(benchId, "Bench press", "barbell")
        val bar =
            """{"kind":"BARBELL","mode":"COUNT","baseKg":%s,"implementCount":1,""" +
                """"plates":[{"sizeKg":5,"count":8}]}"""
        rig.place(gym, """{"name":"Gym","mode":"DESCRIBED","equipment":[${bar.format(20)},${bar.format(15)}]}""")
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithContentDescription("Weight: 82.5 kg").performClick()
        compose.awaitText("WEIGHT · BENCH PRESS · SET 3")

        // Then
        compose.onNodeWithText("Load the bar").assertDoesNotExist()
    }

    @Test
    fun should_drawFrame09_when_aSetsOptionsAreOpened() {
        // Given
        show()
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithContentDescription("Set 3 options").performClick()

        // Then
        compose.awaitText("Set 3")
        compose.onNodeWithText("Kind of set").assertExists()
        compose.onNodeWithText("Weight is").assertDoesNotExist()
        compose.onNode(hasText("Working") and selected).assertExists()
        compose.onNodeWithText("Counts toward records, progression and muscle balance.").assertExists()

        // When
        compose.onNodeWithText("Warm-up").performClick()

        // Then: the type is written at once, and its line changes
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .setType == SetType.WARMUP
        }
        compose.awaitText("Left out of records, progression and muscle balance.")

        // When
        compose.onNode(hasSetTextAction() and hasText("Note for this set")).performTextReplacement("Left shoulder")

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .note == "Left shoulder"
        }
        compose.onNodeWithText("13 / 255").assertExists()

        // When
        compose.onNodeWithText("Done").performClick()

        // Then: the ledger shows the tag in place of the number
        compose.awaitText("W")
    }

    @Test
    fun should_saveTotalForOneSetAndUpdateFocus_when_aDumbbellSetIsChanged() {
        // Given
        val set = set(10, weightKg = 45.0, reps = 10).copy(perSide = true)
        rig = SessionRig(session(bench(set, set.copy(id = uuid(11), setIndex = 1))))
        rig.exercise(benchId, "Dumbbell press", "dumbbell")
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.awaitText("45 kg · each hand · 90 kg total")
        compose.onNodeWithContentDescription("Set 1 options").performClick()
        compose.awaitText("Weight is")
        compose.onNode(hasText("Per hand") and selected).assertHeightIsAtLeast(48.dp)

        // When
        compose.onNodeWithText("Total").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.await {
            !rig
                .stored()
                .exercises
                .single()
                .sets
                .first()
                .perSide
        }
        compose.await { compose.onAllNodes(hasText("Total") and selected).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(
            listOf(set.copy(perSide = false), set.copy(id = uuid(11), setIndex = 1)),
            rig
                .stored()
                .exercises
                .single()
                .sets,
        )

        // When / Then
        compose.onNodeWithText("Done").performScrollTo().performClick()
        compose.awaitText("45 kg total · 22.5 kg each hand")
        compose.onNodeWithContentDescription("Weight: 45 kg total").assertExists()

        // When the first set is switched back
        compose.onNodeWithContentDescription("Set 1 options").performClick()
        compose.awaitText("Weight is")
        compose.onNodeWithText("Per hand").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises
                .single()
                .sets
                .first()
                .perSide
        }
    }

    @Test
    fun should_letAnExistingPerHandFlagBeCleared_when_equipmentIsNotDumbbell() {
        // Given
        show(bench(set(10, weightKg = 45.0, reps = 10).copy(perSide = true)))
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Set 1 options").performClick()
        compose.awaitText("Weight is")

        // When
        compose.onNodeWithText("Total").performClick()

        // Then
        compose.await {
            !rig
                .stored()
                .exercises
                .single()
                .sets
                .single()
                .perSide
        }
        compose.await { compose.onAllNodes(hasText("Weight is")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_capTheNote_when_itRunsPastTheServerLimit() {
        // Given
        show()
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Set 3 options").performClick()
        compose.awaitText("Kind of set")

        // When
        compose.onNode(hasSetTextAction() and hasText("Note for this set")).performTextReplacement("x".repeat(300))

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .note
                ?.length == 255
        }
        compose.onNodeWithText("255 / 255").assertExists()

        // When: emptied, the note is none
        compose.onNode(hasSetTextAction() and hasText("Note for this set")).performTextReplacement("")
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[2]
                .note == null
        }
    }

    @Test
    fun should_editALoggedSet_when_itsRowIsOpened() {
        // Given
        show()
        compose.awaitText("Bench press")

        // When: one row open at a time, so the live set closes
        compose.onNodeWithContentDescription("Edit set 1: 82.5 kg · 5 reps").performClick()
        compose.awaitText("Close set 1")
        compose.onNode(hasSetTextAction() and hasText("Reps")).performTextReplacement("4")

        // Then: still logged, now with four
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .reps == 4
        }
        assertEquals(
            true,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .completed,
        )

        // When
        compose.onNodeWithText("Close set 1").performClick()

        // Then: the live set is open again
        compose.awaitText("Log set 3")
        compose.onNodeWithContentDescription("Weight: 82.5 kg").assertExists()
    }

    private val fresh =
        bench(
            set(12, 0, weightKg = 82.5, reps = 5),
            set(13, 1, weightKg = 82.5, reps = 5),
            set(14, 2, weightKg = 82.5, reps = 5),
        )

    @Test
    fun should_drawFrame10AndAddTheRungs_when_warmUpsAreChosen() {
        // Given: no place, so the rungs fall on the standard 2.5 kg grid
        show(fresh, placeId = null)
        compose.awaitText("Bench press")

        // When
        compose.onNodeWithText("Add warm-ups").performScrollTo().performClick()

        // Then
        compose.awaitText("Warm-up sets")
        compose.onNodeWithText("BENCH PRESS · FIRST WORKING SET 82.5 KG").assertExists()
        compose.onNodeWithText("20 kg × 10").assertExists()
        compose.onNodeWithText("bar").assertExists()
        compose.onNodeWithText("32.5 kg × 5").assertExists()
        compose.onNodeWithText("40 %").assertExists()
        compose.onNodeWithText("47.5 kg × 3").assertExists()
        compose.onNodeWithText("65 kg × 2").assertExists()
        compose.onNodeWithText("Rest after a warm-up set is 1:00.").assertExists()
        compose.onNodeWithText("Add 4 warm-up sets").assertExists()

        // When
        compose.onNodeWithContentDescription("Remove 65 kg × 2").performClick()
        compose.onNodeWithText("Add 3 warm-up sets").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets.size == 6
        }
        val sets = rig.stored().exercises[0].sets
        assertEquals(listOf(SetType.WARMUP, SetType.WARMUP, SetType.WARMUP), sets.take(3).map { it.setType })
        assertEquals(listOf(20.0, 32.5, 47.5), sets.take(3).map { it.weightKg })
        assertEquals((0..5).toList(), sets.map { it.setIndex })
        compose.await { compose.onAllNodes(hasText("Add warm-ups")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_countTheRungsLeft_when_theyAreRemoved() {
        // Given
        show(fresh, placeId = null)
        compose.awaitText("Bench press")
        compose.onNodeWithText("Add warm-ups").performScrollTo().performClick()
        compose.awaitText("Add 4 warm-up sets")

        // When
        listOf("Remove 65 kg × 2", "Remove 47.5 kg × 3", "Remove 32.5 kg × 5").forEach {
            compose.onNodeWithContentDescription(it).performClick()
        }

        // Then
        compose.awaitText("Add 1 warm-up set")

        // When
        compose.onNodeWithContentDescription("Remove 20 kg × 10").performClick()

        // Then
        compose.onNodeWithText("Add warm-up sets").assertIsNotEnabled()
    }

    private val dumbbellRack =
        """{"name":"Gym","mode":"DESCRIBED","equipment":[{"kind":"FIXED_DUMBBELL","mode":"RANGE","baseKg":0,""" +
            """"implementCount":2,"stepKg":2,"minKg":10,"maxKg":12}]}"""

    /** A Total dumbbell set at a gym with 10 and 12 kg dumbbells, after three per-hand sessions there. */
    private fun showTotal(weightKg: Double) {
        rig = SessionRig(session(bench(set(10, 0, weightKg = weightKg, reps = 8)), placeId = gym))
        rig.exercise(benchId, "Dumbbell press", "dumbbell")
        rig.place(gym, dumbbellRack)
        listOf(10.0, 12.0, 10.0).forEachIndexed { i, kg ->
            rig.seed(
                uuid(800 + i),
                session(
                    bench(set(810 + i, 0, weightKg = kg, reps = 8, completed = true).copy(perSide = true)),
                    status = com.reprise.core.session.SessionStatus.COMPLETED,
                    placeId = gym,
                ),
            )
        }
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.await { rig.viewModel.model.value != null }
        compose.awaitText("Dumbbell press")
    }

    @Test
    fun should_offerNoWarmUp_when_aTotalDumbbellSetHasNoPairOfRungsBelowIt() {
        // Given / When: 24 kg total is 12 kg a hand, and 10 kg is above 80 % of that
        showTotal(24.0)

        // Then: one 12 kg bell is never offered as a 12 kg total
        compose.await { compose.onAllNodes(hasText("Add warm-ups")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_saveTheTotalOfAPair_when_aRungIsChosenForATotalDumbbellSet() {
        // Given
        showTotal(20.0)
        compose.onNodeWithContentDescription("Weight: 20 kg total").performClick()
        compose.awaitText("WEIGHT · DUMBBELL PRESS · SET 1")

        // When: the 12 kg rung
        compose.onNodeWithContentDescription("24 kg").performClick()
        compose.onNodeWithText("Use 24 kg").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .weightKg == 24.0
        }
        assertEquals(
            false,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .perSide,
        )
    }

    @Test
    fun should_saveTheNextPair_when_dumbbellHistoryMixesSidedness() {
        // Given
        rig = SessionRig(session(bench(set(10, 0, weightKg = 40.0, reps = 8)), placeId = gym))
        rig.exercise(benchId, "Dumbbell press", "dumbbell")
        listOf(40.0 to false, 22.0 to true, 48.0 to false).forEachIndexed { i, (kg, perSide) ->
            rig.seed(
                uuid(800 + i),
                session(
                    bench(set(810 + i, 0, weightKg = kg, reps = 8, completed = true).copy(perSide = perSide)),
                    status = SessionStatus.COMPLETED,
                    placeId = gym,
                ),
            )
        }
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.awaitText("Dumbbell press")

        // When
        compose.onNodeWithContentDescription("Weight: 40 kg total").performClick()
        compose.awaitText("WEIGHT · DUMBBELL PRESS · SET 1")
        compose.onNodeWithContentDescription("44 kg").assertExists()
        compose.onNodeWithContentDescription("48 kg").assertExists()
        compose.onNodeWithContentDescription("52 kg").performClick()
        compose.onNodeWithText("Use 52 kg").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .weightKg == 52.0
        }
        assertEquals(
            false,
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .perSide,
        )
    }

    @Test
    fun should_offerPerHandWeights_when_aPerHandSetFollowsTotalHistory() {
        // Given
        rig = SessionRig(session(bench(set(10, 0, weightKg = 20.0, reps = 8).copy(perSide = true)), placeId = gym))
        rig.exercise(benchId, "Dumbbell press", "dumbbell")
        listOf(40.0, 44.0, 48.0).forEachIndexed { i, kg ->
            rig.seed(
                uuid(820 + i),
                session(
                    bench(set(830 + i, 0, weightKg = kg, reps = 8, completed = true).copy(perSide = false)),
                    status = SessionStatus.COMPLETED,
                    placeId = gym,
                ),
            )
        }
        compose.setContent { SessionScreen(rig.viewModel, onBack = {}) }
        compose.awaitText("Dumbbell press")

        // When
        compose.onNodeWithContentDescription("Weight: 20 kg each hand").performClick()
        compose.awaitText("WEIGHT · DUMBBELL PRESS · SET 1")
        compose.onNodeWithContentDescription("52 kg").assertDoesNotExist()
        compose.onNodeWithContentDescription("26 kg").performClick()
        compose.onNodeWithText("Use 26 kg").performClick()

        // Then
        compose.await {
            rig
                .stored()
                .exercises[0]
                .sets[0]
                .weightKg == 26.0
        }
    }

    @Test
    fun should_offerNoWarmUps_when_aSetIsAlreadyLogged() {
        // Given / When
        show()
        compose.awaitText("Bench press")

        // Then
        compose.onNodeWithText("Add warm-ups").assertDoesNotExist()
    }
}
