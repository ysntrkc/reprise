package com.reprise.app.place

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.equipment.RackMode
import com.reprise.core.equipment.RackPlate
import com.reprise.core.equipment.parseRack
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val GYM = "00000000-0000-7000-8000-0000000000b1"

private const val BAR =
    """{"kind":"BARBELL","mode":"COUNT","baseKg":20,"implementCount":1,"plates":[{"sizeKg":25,"count":4},{"sizeKg":5,"count":2}]}"""
private const val FIXED =
    """{"kind":"FIXED_DUMBBELL","mode":"RANGE","baseKg":0,"implementCount":2,"minKg":2,"maxKg":40,"stepKg":2}"""
private const val LB_BAR =
    """{"kind":"BARBELL","mode":"COUNT","unit":"lb","base":45,"implementCount":1,"plates":[{"size":45,"count":2}]}"""

/** Frame 24: one place's equipment, entry by entry. */
@RunWith(RobolectricTestRunner::class)
class RackScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = PlacesRig()
    private var saved = 0
    private var back = 0

    @After
    fun tearDown() = rig.close()

    private fun show(id: String = GYM) {
        compose.setContent { RackScreen(rig.rack(id), onSaved = { saved++ }, onBack = { back++ }) }
        compose.await { rig.rack(id).loaded }
    }

    private fun stored() = parseRack(rig.stored(GYM)!!["equipment"])

    private fun field(label: String) = compose.onNode(hasText(label) and hasSetTextAction())

    private fun removals() =
        kotlinx.coroutines.runBlocking {
            com.reprise.app.data.db
                .OutboxRepository(
                    rig.db,
                ).pendingFor("PLACE", GYM)!!
                .payload!!
                .jsonObject["removeNativeEquipment"]
                ?: kotlinx.serialization.json.JsonArray(emptyList())
        }

    private fun save() {
        compose.onNodeWithText("Save equipment").performClick()
    }

    @Test
    fun should_drawFrame24_when_aPlaceHoldsABarAndDumbbells() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR,$FIXED]")

        // When
        show()

        // Then: the place, the note, and a card per entry
        compose.awaitText("Gym")
        compose
            .onNodeWithText(
                "Describe only what's limited. Anything not listed counts as a full rack.",
            ).assertExists()
        compose.onNodeWithText("Barbell").assertExists()
        field("Bar weight").assertExists()
        compose.onNodeWithText("PLATES · TOTAL").assertExists()
        compose.onNodeWithText("2 per side").assertExists()
        compose.onNodeWithContentDescription("More 25 kg plates").assertExists()
        compose.onNodeWithText("6 weights").assertExists()
        compose.onNodeWithText("20 · 30 · 70 · 80 · 120 · 130").assertExists()
        compose.onNodeWithText("Fixed dumbbells").performScrollTo()
        field("Lightest").assertExists()
        field("Heaviest").assertExists()
        field("Handle weight").assertDoesNotExist()
        compose.onNodeWithText("20 weights").assertExists()
        compose.onNodeWithText("2 · 4 · 6 · 8 · 10 · 12 · 14 · 16 · 18 · 20 · 22 · 24").assertExists()
        compose.onNodeWithText("+ 8 more, up to 40 kg").assertExists()
        // Only what the place lacks can be added
        compose.onNodeWithText("+ Add loadable dumbbells").assertExists()
        compose.onNodeWithText("+ Add barbell").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back to Places").performClick()
        assertEquals(1, back)
    }

    @Test
    fun should_countPlates_when_theSteppersAreTapped() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()

        // When: two more 25s, one fewer 5 (a pair per side is two plates)
        compose.onNodeWithContentDescription("More 25 kg plates").performClick()
        compose.onNodeWithContentDescription("More 25 kg plates").performClick()
        compose.onNodeWithContentDescription("Fewer 5 kg plates").performClick()

        // Then: the reach follows at once
        compose.awaitText("3 per side")
        compose.awaitText("4 weights")
        compose.onNodeWithText("6 weights").assertDoesNotExist()

        // When
        save()

        // Then: written, and the editor leaves
        compose.await { saved == 1 }
        assertEquals(listOf(RackPlate(25.0, 6), RackPlate(5.0, 1)), stored().single().plates)
        assertEquals("DESCRIBED", rig.stored(GYM)!!["mode"]!!.jsonPrimitive.content)
    }

    @Test
    fun should_stopTheSteppers_when_aCountReachesZeroOrAHundred() {
        // Given
        rig.place(
            GYM,
            "Gym",
            equipment =
                """[{"kind":"BARBELL","mode":"COUNT","baseKg":20,"implementCount":1,"plates":[{"sizeKg":25,"count":0},{"sizeKg":5,"count":100}]}]""",
        )

        // When
        show()

        // Then
        compose.onNodeWithContentDescription("Fewer 25 kg plates").assertIsNotEnabled()
        compose.onNodeWithContentDescription("More 5 kg plates").assertIsNotEnabled()
    }

    @Test
    fun should_addAndRemovePlateSizes_when_asked() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()

        // When: a new size, then one the bar already has
        field("New plate size (kg)").performTextInput("2,5")
        compose.onNodeWithText("+ Add a plate size").performClick()
        compose.awaitText("2.5")
        field("New plate size (kg)").performTextInput("25")
        compose.onNodeWithText("+ Add a plate size").performClick()
        compose.onNodeWithContentDescription("Remove 5 kg plate size").performClick()
        save()

        // Then: added at zero, the repeat ignored, the removed size gone
        compose.await { saved == 1 }
        assertEquals(listOf(RackPlate(25.0, 4), RackPlate(2.5, 0)), stored().single().plates)
    }

    @Test
    fun should_refuseAPlateSize_when_theRuleSaysNo() {
        // Given: pound plates go in 0.05 lb steps
        rig.place(GYM, "Gym", equipment = "[$LB_BAR]")
        show()

        // When
        field("New plate size (lb)").performTextInput("2.33")
        compose.onNodeWithText("+ Add a plate size").performClick()

        // Then
        compose.awaitText("Pound plate sizes go in 0.05 lb steps.")
        compose.onNodeWithText("2.33").assertExists()

        // When: typing again clears it
        field("New plate size (lb)").performTextInput("5")
        compose.await {
            compose
                .onAllNodes(
                    hasText("Pound plate sizes go in 0.05 lb steps."),
                ).fetchSemanticsNodes()
                .isEmpty()
        }
    }

    @Test
    fun should_switchToAFullRack_when_itsModeIsPicked() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()

        // When
        compose.onNodeWithText("Full rack").performClick()
        field("Smallest jump").performTextInput("2.5")

        // Then
        compose.awaitText("Reprise just assumes a full rack: every weight above the bar, stepped by the smallest jump.")
        save()
        compose.await { saved == 1 }
        val entry = stored().single()
        assertEquals(RackMode.PLENTIFUL, entry.mode)
        assertEquals(2.5, entry.step!!, 0.0)
    }

    @Test
    fun should_editTheRangeAndTheBar_when_typed() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR,$FIXED]")
        show()

        // When
        field("Bar weight").performTextClearance()
        field("Bar weight").performTextInput("15")
        field("Heaviest").performScrollTo().performTextClearance()
        field("Heaviest").performTextInput("30")
        save()

        // Then
        compose.await { saved == 1 }
        val (bar, fixed) = stored()
        assertEquals(15.0, bar.base, 0.0)
        assertEquals(30.0, fixed.max!!, 0.0)
        assertEquals(RackMode.RANGE, fixed.mode)
    }

    @Test
    fun should_addAKindInTheChosenUnit_when_continued() {
        // Given
        rig.place(GYM, "Gym")
        show()
        compose.awaitText("No equipment described yet. Reprise just assumes a full rack until you add some.")

        // When
        compose.onNodeWithText("+ Add barbell").performClick()
        compose.awaitText("Which unit is printed on them?")
        compose.onNodeWithText("NEW · BARBELL").assertExists()
        compose.onNodeWithText("+ Add barbell").assertDoesNotExist()
        compose.onNodeWithText("lb").performClick()
        compose.onNodeWithText("Continue in lb").performClick()

        // Then: a pound bar with US plates at zero
        compose.awaitText("LB")
        field("New plate size (lb)").assertExists()
        save()
        compose.await { saved == 1 }
        val entry = stored().single()
        assertEquals(WeightUnit.LB, entry.unit)
        assertEquals(45.0, entry.base, 0.0)
    }

    @Test
    fun should_queueTheRemoval_when_aNativeEntryIsRemoved() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$LB_BAR,$FIXED]")
        show()

        // When
        compose.onNodeWithContentDescription("Remove Barbell (lb)").performClick()
        save()

        // Then: the pound bar goes by an explicit removal, the rest stays
        compose.await { saved == 1 }
        assertEquals(listOf("FIXED_DUMBBELL"), stored().map { it.kind })
        assertEquals("""[{"kind":"BARBELL","unit":"lb"}]""", removals().toString())
    }

    @Test
    fun should_cancelTheRemoval_when_theKindIsAddedBack() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$LB_BAR]")
        show()

        // When
        compose.onNodeWithContentDescription("Remove Barbell (lb)").performClick()
        compose.onNodeWithText("+ Add barbell").performClick()
        compose.onNodeWithText("lb").performClick()
        compose.onNodeWithText("Continue in lb").performClick()
        save()

        // Then: no removal rides along
        compose.await { saved == 1 }
        assertEquals("[]", removals().toString())
    }

    @Test
    fun should_goBackToInferred_when_everyEntryIsRemoved() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()

        // When
        compose.onNodeWithContentDescription("Remove Barbell (kg)").performClick()
        save()

        // Then: a kilogram entry goes by omission, never by an explicit removal
        compose.await { saved == 1 }
        assertEquals("INFERRED", rig.stored(GYM)!!["mode"]!!.jsonPrimitive.content)
        assertEquals("[]", removals().toString())
    }

    @Test
    fun should_warn_when_aKindIsHeldInBothUnits() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR,$LB_BAR]")

        // When
        show()

        // Then
        compose.awaitText("Two barbells here")
        compose
            .onNodeWithText(
                "Weight suggestions for barbell lifts are off until one is removed. Remove the one you don't use.",
            ).assertExists()
    }

    @Test
    fun should_leaveADoubleEntryAlone_when_itIsStoredTwice() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR,$BAR,$FIXED]")

        // When
        show()

        // Then: the double cannot be edited, the rest can, and no second barbell can be added
        compose.awaitText(
            "Barbell (kg) is listed more than once, so it cannot be edited here. The other equipment can still be changed.",
        )
        compose.onNodeWithText("Fixed dumbbells").assertExists()
        compose.onNodeWithText("+ Add barbell").assertDoesNotExist()
        assertEquals(listOf("FIXED_DUMBBELL"), rig.rack(GYM).entries.map { it.kind })
    }

    @Test
    fun should_refuseToSave_when_aFieldIsWrong() {
        // Given: a pound bar off the 0.1 lb grid
        rig.place(GYM, "Gym", equipment = "[$LB_BAR]")
        show()

        // When
        field("Bar weight").performTextClearance()
        field("Bar weight").performTextInput("45.05")
        save()

        // Then: the field is marked, nothing is written, and nothing is reached
        compose.awaitText("Fix the marked fields before saving.")
        compose.onNodeWithText("Pound loads go in 0.1 lb steps.").assertExists()
        compose.onNodeWithText("0 weights").assertExists()
        assertEquals(0, saved)
        assertEquals(45.0, stored().single().base, 0.0)
    }

    @Test
    fun should_sayWhy_when_theSaveFails() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()
        rig.writeFails = IllegalStateException("No room left")

        // When
        save()

        // Then: said, and Save is offered again
        compose.awaitText("No room left")
        assertEquals(0, saved)
        compose.onNodeWithText("Save equipment").assertExists()
    }

    @Test
    fun should_saySaving_when_theWriteIsInFlight() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()
        rig.describeGate = CompletableDeferred()

        // When
        save()

        // Then
        compose.awaitText("Saving…")
        compose.onNodeWithText("Cancel").assertIsNotEnabled()
        rig.describeGate!!.complete(Unit)
        compose.await { saved == 1 }
    }

    @Test
    fun should_saveOnce_when_saveIsTappedTwiceInOneFrame() {
        // Given: the second tap lands before the disabled button is drawn
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()
        rig.describeGate = CompletableDeferred()
        val rack = rig.rack(GYM)

        // When
        compose.runOnIdle {
            rack.save { saved++ }
            rack.save { saved++ }
        }
        rig.describeGate!!.complete(Unit)

        // Then: one write, one way out
        compose.await { !rack.saving }
        compose.runOnIdle { assertEquals(1, saved) }
    }

    @Test
    fun should_leaveWithoutSaving_when_cancelled() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()

        // When
        compose.onNodeWithContentDescription("More 25 kg plates").performClick()
        compose.onNodeWithText("Cancel").performClick()

        // Then
        assertEquals(1, back)
        assertEquals(
            4,
            stored()
                .single()
                .plates
                .first()
                .count,
        )
    }

    @Test
    fun should_sayItIsNotHere_when_thePlaceIsMissing() {
        // When
        show(id = "00000000-0000-7000-8000-0000000000ff")

        // Then
        compose.awaitText("This place is not on this device.")
        compose.onNodeWithText("Back to places").performClick()
        assertEquals(1, back)
    }

    @Test
    fun should_keepTheEdits_when_thePlaceChangesUnderneath() {
        // Given
        rig.place(GYM, "Gym", equipment = "[$BAR]")
        show()
        compose.onNodeWithContentDescription("More 25 kg plates").performClick()

        // When: a pull rewrites the row
        rig.place(GYM, "Gym", equipment = "[$FIXED]")

        // Then: the editor keeps what it loaded and what was typed
        compose.awaitText("Barbell")
        compose.waitForIdle()
        compose.onNodeWithText("Fixed dumbbells").assertDoesNotExist()
        assertEquals(
            5,
            rig
                .rack(GYM)
                .entries
                .single()
                .plates
                .first()
                .count,
        )
    }

    @Test
    fun should_neverOfferASecondCopy_when_aKindIsStoredUnreadably() {
        // Given: a pound bar this app cannot read
        rig.place(
            GYM,
            "Gym",
            equipment = """[{"kind":"BARBELL","mode":"COUNT","unit":"lb","base":"heavy","implementCount":1},$FIXED]""",
        )

        // When
        show()

        // Then
        compose.awaitText("Fixed dumbbells")
        compose.onNodeWithText("+ Add barbell").assertDoesNotExist()
        compose.onNodeWithText("+ Add loadable dumbbells").assertExists()
    }

    @Test
    fun should_askForTheHandle_when_poundLoadableDumbbellsAreAdded() {
        // Given
        rig.place(GYM, "Gym")
        show()

        // When
        compose.onNodeWithText("+ Add loadable dumbbells").performClick()
        compose.onNodeWithText("lb").performClick()
        compose.onNodeWithText("Continue in lb").performClick()
        field("New plate size (lb)").performTextInput("5")
        compose.onNodeWithText("+ Add a plate size").performClick()

        // Then: no handle weight yet, and plates count across both handles
        compose.awaitText("PLATES · TOTAL, BOTH HANDLES")
        compose.onNodeWithText("0 per end, each handle").assertExists()
        assertEquals(
            "",
            field(
                "Handle weight",
            ).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text,
        )
        save()
        compose.awaitText("Enter the handle weight.")
        assertEquals(0, saved)
    }

    @Test
    fun should_storeTheKindsImplementCount_when_theStoredOneIsWrong() {
        // Given: fixed dumbbells stored as one implement
        rig.place(GYM, "Gym", equipment = "[${FIXED.replace("\"implementCount\":2", "\"implementCount\":1")}]")
        show()

        // When
        save()

        // Then: a pair, as the kind says
        compose.await { saved == 1 }
        assertEquals(2, stored().single().implementCount)
    }
}
