package com.reprise.app.place

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val GYM = "00000000-0000-7000-8000-0000000000b1"
private const val HOME = "00000000-0000-7000-8000-0000000000b2"
private const val HOTEL = "00000000-0000-7000-8000-0000000000b3"
private const val CURL = "00000000-0000-7000-8000-0000000000e1"

private const val GYM_RACK =
    """[{"kind":"BARBELL","mode":"COUNT","baseKg":20,"implementCount":1,"plates":[{"sizeKg":25,"count":4},{"sizeKg":5,"count":2}]},
    {"kind":"FIXED_DUMBBELL","mode":"RANGE","baseKg":0,"implementCount":2,"minKg":2,"maxKg":40,"stepKg":2}]"""

/** Frame 23: places and what each one holds. */
@RunWith(RobolectricTestRunner::class)
class PlacesScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = PlacesRig()
    private val edited = mutableListOf<String>()
    private var back = 0

    @After
    fun tearDown() = rig.close()

    private fun show() {
        compose.setContent { PlacesScreen(rig.viewModel, onEdit = { edited += it }, onBack = { back++ }) }
        compose.await { rig.viewModel.state.value != null }
    }

    private fun three() {
        rig.place(GYM, "Gym", equipment = GYM_RACK)
        rig.place(HOME, "Home")
        rig.place(HOTEL, "Hotel gym", archived = true)
        rig.exercise(CURL, "Dumbbell curl", "dumbbell")
        rig.session("1", HOME, CURL, 4.0, 6.0, 24.0)
    }

    @Test
    fun should_drawFrame23_when_placesAreDescribedLearnedAndArchived() {
        // Given
        three()

        // When
        show()

        // Then: a described place lists its rack, a learned one what its sessions show
        compose.awaitText("Places and equipment")
        compose.onNodeWithText("Described").assertExists()
        compose.onNodeWithText("Barbell · 20 kg bar · 2 plate sizes · 6 weights").assertExists()
        compose.onNodeWithText("Fixed dumbbells · 0 kg handles · 2–40 kg range · 20 weights").assertExists()
        compose.onNodeWithText("Edit equipment ›").assertExists()
        compose.onNodeWithText("Learned").assertExists()
        compose.onNodeWithText("No barbell seen").assertExists()
        compose.onNodeWithText("Dumbbells 4–24 kg in 2 kg jumps").assertExists()
        compose.onNodeWithText("Learned from 1 session").assertExists()
        compose.onNodeWithText("Describe equipment ›").assertExists()
        // The archived place waits behind its own heading
        compose.onNodeWithText("Archived (1)").assertExists()
        compose.onNodeWithText("Hotel gym").assertDoesNotExist()
        compose.onNodeWithText("Archived (1)").performClick()
        compose.awaitText("Hotel gym")
        // And Back leaves for Settings
        compose.onNodeWithContentDescription("Back to Settings").performClick()
        assertEquals(1, back)
    }

    @Test
    fun should_openTheRackEditor_when_aPlaceIsTapped() {
        // Given
        three()
        show()

        // When
        compose.onNodeWithContentDescription("Edit equipment at Gym").performClick()
        compose.onNodeWithContentDescription("Describe equipment at Home").performClick()

        // Then
        assertEquals(listOf(GYM, HOME), edited)
    }

    @Test
    fun should_archiveAndBringBack_when_tapped() {
        // Given
        three()
        show()

        // When
        compose.onNodeWithContentDescription("Archive Home").performClick()

        // Then
        compose.await { rig.stored(HOME)!!["archived"]!!.jsonPrimitive.content == "true" }
        compose.awaitText("Archived (2)")

        // When
        compose.onNodeWithText("Archived (2)").performClick()
        compose.onNodeWithContentDescription("Bring back Hotel gym").performClick()

        // Then
        compose.await { rig.stored(HOTEL)!!["archived"]!!.jsonPrimitive.content == "false" }
        compose.awaitText("Archived (1)")
    }

    @Test
    fun should_sayWhatFailed_when_aWriteIsRefused() {
        // Given
        three()
        show()
        rig.writeFails = IllegalStateException("disk full")

        // When
        compose.onNodeWithContentDescription("Archive Gym").performClick()

        // Then
        compose.awaitText("Could not archive Gym. Try again.")

        // When
        compose.onNodeWithText("Archived (1)").performClick()
        compose.onNodeWithContentDescription("Bring back Hotel gym").performClick()
        compose.awaitText("Could not unarchive Hotel gym. Try again.")
        compose.onNodeWithText("Could not archive Gym. Try again.").assertDoesNotExist()

        // When
        compose.onNodeWithText("Name").performTextInput("Office gym")
        compose.onNodeWithText("Add place").performClick()
        compose.awaitText("Could not add the place. Try again.")
        compose.onNodeWithText("Office gym").assertExists()

        // When: the next write goes through, the old failure goes
        rig.writeFails = null
        compose.onNodeWithContentDescription("Archive Gym").performClick()
        compose.await {
            compose
                .onAllNodes(
                    androidx.compose.ui.test
                        .hasText("Could not", substring = true),
                ).fetchSemanticsNodes()
                .isEmpty()
        }
    }

    @Test
    fun should_addAPlaceAndClearTheField_when_aNameIsGiven() {
        // Given
        three()
        show()

        // When
        compose.onNodeWithText("Name").performTextInput("  Office gym ")
        compose.awaitText("13 / 60")
        compose.onNodeWithText("Add place").performClick()

        // Then: trimmed, active, inferred
        compose.await { rig.places().any { it.data.contains("\"Office gym\"") } }
        compose.awaitText("0 / 60")
        compose.awaitText("Office gym")
        assertEquals(4, rig.places().size)
    }

    @Test
    fun should_addNothing_when_theNameIsBlank() {
        // Given
        three()
        show()

        // When
        compose.onNodeWithText("Name").performTextInput("   ")
        compose.onNodeWithText("Add place").performClick()

        // Then: nothing written, and nothing to complain of
        compose.waitForIdle()
        assertEquals(3, rig.places().size)
        compose.onNodeWithText("Could not add the place. Try again.").assertDoesNotExist()
    }

    @Test
    fun should_stopAtSixtyCharacters_when_typing() {
        // Given
        show()

        // When
        compose.onNodeWithText("Name").performTextInput("x".repeat(61))

        // Then
        compose.awaitText("60 / 60")
        compose.onNodeWithText("x".repeat(60)).assertExists()
    }

    @Test
    fun should_warnButStillAdd_when_theNameIsTaken() {
        // Given
        three()
        show()

        // When: case aside, and archived places count
        compose.onNodeWithText("Name").performTextInput(" hotel GYM ")

        // Then
        compose.awaitText("You already have a place named \"hotel GYM\".")
        compose.onNodeWithText("Add place").performClick()
        compose.await { rig.places().size == 4 }
    }

    @Test
    fun should_sayThereAreNone_when_noPlaceIsActive() {
        // Given
        rig.place(HOTEL, "Hotel gym", archived = true)

        // When
        show()

        // Then
        compose.awaitText("No places yet.")
    }
}
