package com.reprise.app.symptom

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.symptom.BODY_REGIONS
import com.reprise.core.symptom.regionLabel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SymptomEditorScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = SymptomEditorRig()

    @After
    fun tearDown() = rig.db.close()

    @Test
    @Config(qualifiers = "en-rUS-w412dp-h915dp")
    fun should_disableTomorrow_when_theDeviceStillShowsToday() {
        // Given
        show()
        // When
        compose.onNodeWithContentDescription("Date").assertHeightIsAtLeast(48.dp).performClick()
        // Then
        compose.onNodeWithText("November 26, 2026", substring = true).assertIsNotEnabled()
        compose.onNodeWithText("November 25, 2026", substring = true).assertIsEnabled().assertIsSelected()
        compose.onNodeWithText("November 24, 2026", substring = true).performClick()
        compose.onNodeWithText("OK").performClick()
        compose.onNodeWithText("24 Nov 2026").assertExists()
    }

    @Test
    fun should_showTheSeverityScaleAndLiveCounter_when_theDraftChanges() {
        // Given
        val model = rig.model()
        show(model)
        val lower = compose.onNodeWithContentDescription("Lower severity")
        lower.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertIsNotEnabled()
        compose.onNodeWithText("0 none").assertExists()
        compose.onNodeWithText("10 worst").assertExists()

        // When
        val raise = compose.onNodeWithContentDescription("Raise severity")
        repeat(10) { raise.assertHeightIsAtLeast(48.dp).performClick() }
        compose.onNodeWithText("Description").performTextInput("Sharp")

        // Then
        raise.assertIsNotEnabled()
        compose.onNodeWithText("5 / 2000").assertExists()
    }

    @Test
    fun should_showRegionsInCoreOrderAndCheckTheSelection_when_openedAgain() {
        // Given
        compose.setContent { RegionPickerSheet("KNEE_LEFT", onDismiss = {}, onSelect = {}) }
        val options = compose.onNodeWithTag("diary-filter-options")

        // When / Then
        val labels = BODY_REGIONS.map(::regionLabel)
        labels.zipWithNext().forEachIndexed { index, (first, next) ->
            options.performScrollToIndex(index)
            val a =
                compose
                    .onNodeWithText(first)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            val b =
                compose
                    .onNodeWithText(next)
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            assertTrue("$first comes before $next", a < b)
        }
        options.performScrollToNode(hasText("Left knee"))
        compose.onNodeWithText("Left knee").assertIsSelected()
        compose.onNodeWithContentDescription("Close").assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun should_keepTheResolvedLinkAvailable_when_editingAnEntry() {
        // Given
        runBlocking {
            rig.seedEntry()
            rig.seedLinks()
        }
        show(rig.model(SymptomEditorRig.ENTRY), editing = true)
        compose.awaitText("Sharp on descent")
        compose.onNodeWithText("Edit symptom").assertExists()

        // When / Then
        openField("Issue")
        compose.onNodeWithText("None").assertExists()
        option("Patellar tendon").assertIsSelected()
        compose.onNodeWithText("Stiff ankle").assertExists()
        compose.onNodeWithText("Other resolved issue").assertDoesNotExist()
        compose.onNodeWithText("New issue").assertExists()
    }

    @Test
    fun should_showCoreErrorsUnderTheFields_when_savingAnInvalidIssue() {
        // Given
        show()
        openField("Issue")
        compose.onNodeWithText("New issue").performClick()
        // When
        compose.onNodeWithText("Save symptom").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasText("A title is required"))
        compose.awaitText("A title is required")
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasText("Required"))
        compose.onNodeWithText("Required").assertExists()
    }

    @Test
    fun should_saveTheNewIssueRegion_when_theUserSelectsIt() {
        // Given
        val model = rig.model()
        model.setRegion("KNEE_LEFT")
        show(model)
        openField("Issue")
        option("New issue").performClick()
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasText("New issue title"))
        compose.onNodeWithText("New issue title").performTextInput("Patellar tendon")
        compose.runOnIdle { assertEquals("Patellar tendon", model.draft.value?.issueTitle) }

        // When
        openField("New issue region")
        option("No region").assertIsSelected()
        compose.onNodeWithTag("diary-filter-options").performScrollToNode(hasText("Left knee"))
        option("Left knee").performClick()
        compose.runOnIdle { assertEquals("KNEE_LEFT", model.draft.value?.issueRegion) }
        compose
            .onNodeWithText("Save symptom")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        // Then
        compose.await { model.draft.value?.savedId != null }
        val queued = runBlocking { rig.db.outbox().allOrdered() }
        assertEquals(listOf("SYMPTOM_ISSUE", "SYMPTOM_ENTRY"), queued.map { it.entityType })
    }

    @Test
    fun should_disableTheOtherExerciseField_when_aLinkOrNameIsSet() {
        // Given
        runBlocking { rig.seedLinks() }
        show()
        openField("Session")
        compose.awaitText("25 Nov 2026 · Push A")
        compose.onNodeWithText("25 Nov 2026 · Push A").performClick()

        // When / Then
        openField("Exercise")
        compose.onNodeWithText("Bench press").performClick()
        val name = compose.onNodeWithText("Exercise name")
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasText("Exercise name"))
        name.assertIsNotEnabled()
        compose.onNodeWithText("For an exercise not in the list. Clear Exercise to type one.").assertExists()
        openField("Exercise")
        option("None").performClick()
        name.performTextInput("Floor press")
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasContentDescription("Exercise"))
        compose.onNodeWithContentDescription("Exercise").assertIsNotEnabled()
    }

    private fun option(label: String) =
        compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag("diary-filter-options")))

    private fun show(
        model: SymptomEditorViewModel = rig.model(),
        editing: Boolean = false,
    ) {
        compose.setContent { SymptomEditorScreen(model, editing, onBack = {}) }
    }

    private fun openField(label: String) {
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasContentDescription(label))
        compose.onNodeWithContentDescription(label).assertHeightIsAtLeast(48.dp).performClick()
    }
}
