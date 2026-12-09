package com.reprise.app.session.screen

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.reprise.core.equipment.NativeRackEntry
import com.reprise.core.equipment.RackMode
import com.reprise.core.equipment.RackPlate
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The PWA's `LoadVisual` captions and warnings. */
@RunWith(RobolectricTestRunner::class)
class LoadVisualTest {
    @get:Rule val compose = createComposeRule()

    private val poundBar =
        NativeRackEntry(
            "BARBELL",
            RackMode.COUNT,
            WeightUnit.LB,
            base = 45.0,
            implementCount = 1,
            plates = listOf(RackPlate(45.0, 4)),
        )

    @Test
    fun should_keepTheTenKiloBar_when_anEzCurlMeetsAPoundRack() {
        // Given / When: a BARBELL rack describes the Olympic bar, never an EZ bar's
        val load = barLoad(30.0, "e-z curl bar", poundBar)

        // Then
        assertEquals(WeightUnit.KG, load.unit)
        assertEquals("10 kg bar · per side 10", load.caption)
    }

    @Test
    fun should_drawNoBar_when_twoEntriesOfTheKindLeaveItAmbiguous() {
        // Given / When
        compose.setContent {
            LoadVisual(
                "barbell",
                60.0,
                bodyweight = false,
                rack = null,
                rackOff = true,
                unit = WeightUnit.KG,
                perSide = false,
            )
        }

        // Then: the figure alone
        compose.onNodeWithText("60 kg").assertExists()
        assertTrue(compose.onAllNodes(hasText("per side", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun should_labelEachDumbbellWithHalfTheWeight_when_weightIsTotal() {
        // Given / When
        compose.setContent {
            LoadVisual(
                "dumbbell",
                45.0,
                bodyweight = false,
                rack = null,
                rackOff = false,
                unit = WeightUnit.KG,
                perSide = false,
            )
        }

        // Then
        compose.onNodeWithText("45 kg total · 22.5 kg each hand").assertExists()
        compose.onAllNodes(hasText("22.5")).assertCountEquals(2)
    }

    @Test
    fun should_labelEachDumbbellWithTheLoggedWeight_when_weightIsPerHand() {
        // Given / When
        compose.setContent {
            LoadVisual(
                "dumbbell",
                20.0,
                bodyweight = false,
                rack = null,
                rackOff = false,
                unit = WeightUnit.KG,
                perSide = true,
            )
        }

        // Then
        compose.onNodeWithText("20 kg · each hand · 40 kg total").assertExists()
        compose.onAllNodes(hasText("20")).assertCountEquals(2)
    }

    @Test
    fun should_warn_when_theBarAloneIsHeavierThanTheLoad() {
        // Given / When
        compose.setContent {
            LoadVisual(
                "barbell",
                15.0,
                bodyweight = false,
                rack = null,
                rackOff = false,
                unit = WeightUnit.KG,
                perSide = false,
            )
        }

        // Then
        compose.onNodeWithText("The bar alone is heavier than the logged load.").assertExists()
    }
}
