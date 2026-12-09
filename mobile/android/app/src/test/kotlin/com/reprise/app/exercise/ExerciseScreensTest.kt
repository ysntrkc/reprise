package com.reprise.app.exercise

import android.graphics.Bitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.db.stop
import com.reprise.app.place.PlacesRig
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

internal const val BENCH = "bench"
internal const val LANDMINE = "landmine"

internal fun PlacesRig.seedLibrary() {
    seed(
        "EXERCISE",
        BENCH,
        """{"name":"Bench press","equipment":"barbell","level":"beginner","mechanic":"compound","force":"push",
            "category":"strength","primaryMuscles":["chest"],"secondaryMuscles":["shoulders","triceps"],
            "instructions":["Lower the bar."],"imagePaths":["Bench_Press/0.jpg","Bench_Press/1.jpg"],
            "source":"WGER","licenseCode":"CC-BY-SA-4.0","licenseAuthor":"Sam","version":1}""",
    )
    seed(
        "EXERCISE",
        LANDMINE,
        """{"name":"Landmine press","ownerId":"me","equipment":"barbell","category":"strength","level":"intermediate",
            "primaryMuscles":["shoulders"],"version":2}""",
    )
    exercise("curl", "Dumbbell curl", "dumbbell")
    place("gym", "Gym")
    session("s1", "gym", BENCH, 82.5)
}

@RunWith(RobolectricTestRunner::class)
class ExerciseScreensTest {
    @get:Rule val compose = createComposeRule()
    private val rig = PlacesRig()
    private val models = mutableListOf<androidx.lifecycle.ViewModel>()

    @After
    fun tearDown() {
        models.forEach { it.stop() }
        rig.close()
    }

    private fun clickable(label: String) = compose.onNode(hasText(label) and hasClickAction())

    @Test
    fun should_showRecentAndCombinedFilters_when_browsingExercises() {
        // Given
        rig.seedLibrary()
        val library = ExercisesViewModel(rig.reads).also { models += it }
        val opened = mutableListOf<String>()
        var created = 0
        compose.setContent { ExercisesScreen(library, { opened += it }, { created++ }) }

        // When: browse and open a recent exercise
        compose.awaitText("RECENTLY USED")
        compose.onNodeWithText("ALL EXERCISES").assertExists()
        compose.onNodeWithText("barbell · shoulders").assertExists()
        compose.onAllNodes(hasText("Mine")).let { assertEquals(2, it.fetchSemanticsNodes().size) }
        compose.onAllNodes(hasText("Bench press") and hasClickAction())[0].performClick()
        clickable("New").performClick()

        // Then: the actions open the expected destinations
        assertEquals(listOf(BENCH), opened)
        assertEquals(1, created)

        // When: apply a muscle, a category and a level
        clickable("Muscle").performClick()
        compose.awaitText("chest")
        clickable("chest").performClick()
        compose.awaitText("1 MATCH")
        clickable("More").performClick()
        compose.awaitText("More filters")
        compose.onNodeWithText("CATEGORY").assertExists()
        compose.onNodeWithText("LEVEL").assertExists()
        clickable("strength").performClick()
        clickable("intermediate").performClick()
        clickable("Show exercises").performClick()

        // Then: the filters intersect and clearing restores Recent
        compose.awaitText("No exercises match.")
        compose.onNodeWithText("0 MATCHES").assertExists()
        compose.onNodeWithText("RECENTLY USED").assertDoesNotExist()
        clickable("Clear filters").performClick()
        compose.awaitText("RECENTLY USED")
        compose
            .onNode(hasText("dumbbell") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .performClick()
        compose.awaitText("1 MATCH")
        compose.onNodeWithText("Dumbbell curl").assertExists()
    }

    @Test
    fun should_drawCatalogueDetail_when_theExerciseHasPicturesAndHistory() {
        // Given
        rig.seedLibrary()
        val detail = ExerciseDetailViewModel(BENCH, rig.reads, flowOf(WeightUnit.KG)) { _, _ -> error("read only") }
        models += detail

        // When
        compose.setContent {
            ExerciseDetailScreen(
                detail,
                { _, _ -> Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) },
                onBack = {},
                onEdit = {},
                onDeleted = {},
                onProgress = {},
            )
        }

        // Then
        compose.awaitText("Bench press")
        compose.onNodeWithContentDescription("Back to exercises").assertExists()
        compose.onNodeWithContentDescription("More").assertDoesNotExist()
        compose.onNodeWithContentDescription("Bench press, position 1").assertExists()
        compose.onNodeWithContentDescription("Bench press, position 2").assertExists()
        compose.onNodeWithText("YOUR LAST TIME").assertExists()
        compose.onNodeWithText("Tue 10 Nov · Gym").assertExists()
        compose.onNodeWithText("82.5 kg × 5").assertExists()
        compose.onNodeWithText("Main").assertExists()
        compose.onNodeWithText("Also").assertExists()
        compose.onNodeWithText("Logged as").assertExists()
        compose.onNodeWithText("HOW TO").assertExists()
        compose
            .onNodeWithText(
                "From wger.de · Licence CC BY-SA 4.0 · By Sam · Formatting converted to plain text.",
            ).assertExists()
    }

    @Test
    fun should_closeTheGap_when_aPictureCannotLoad() {
        // Given
        rig.seedLibrary()
        val detail = ExerciseDetailViewModel(BENCH, rig.reads, flowOf(WeightUnit.KG)) { _, _ -> error("read only") }
        models += detail

        // When: only the second position's picture loads
        compose.setContent {
            ExerciseDetailScreen(detail, { path, _ ->
                if (path.endsWith("/1.jpg")) Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) else null
            }, onBack = {}, onEdit = {}, onDeleted = {}, onProgress = {})
        }

        // Then: it moves into the first cell and keeps its accessible name
        val second = compose.onNodeWithContentDescription("Bench press, position 2")
        compose.await { runCatching { second.assertExists() }.isSuccess }
        assertEquals(16.dp, second.getUnclippedBoundsInRoot().left)
        compose.onNodeWithContentDescription("Bench press, position 1").assertDoesNotExist()
    }

    @Test
    fun should_creditFreeExerciseDbWithLinks_when_theExerciseComesFromIt() {
        // Given
        rig.seed(
            "EXERCISE",
            "squat",
            """{"name":"Barbell squat","source":"FREE_EXERCISE_DB","imagePaths":["Barbell_Squat/0.jpg"],"version":1}""",
        )
        val detail = ExerciseDetailViewModel("squat", rig.reads, flowOf(WeightUnit.KG)) { _, _ -> error("read only") }
        models += detail

        // When
        compose.setContent { ExerciseDetailScreen(detail, { _, _ -> null }, {}, {}, {}, {}) }

        // Then: the credit names the collection and links it and its licence
        val credit = "From free-exercise-db · Public domain (Unlicense) · Pictures from the same collection."
        compose.awaitText(credit)
        val text =
            compose
                .onNodeWithText(credit)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
        val links =
            text.getLinkAnnotations(0, text.length).associate {
                text.substring(it.start, it.end) to (it.item as LinkAnnotation.Url).url
            }
        assertEquals(
            mapOf(
                "free-exercise-db" to "https://github.com/yuhonas/free-exercise-db",
                "Public domain (Unlicense)" to "https://unlicense.org/",
            ),
            links,
        )
    }

    @Test
    fun should_showNoSourceCredit_when_theExerciseIsMine() {
        // Given
        rig.seed("EXERCISE", "mine", """{"name":"Landmine press","ownerId":"me","source":"USER","version":1}""")
        val detail = ExerciseDetailViewModel("mine", rig.reads, flowOf(WeightUnit.KG)) { _, _ -> error("read only") }
        models += detail

        // When
        compose.setContent { ExerciseDetailScreen(detail, { _, _ -> null }, {}, {}, {}, {}) }

        // Then
        compose.awaitText("Landmine press")
        compose.onNode(hasText("From ", substring = true)).assertDoesNotExist()
    }

    @Test
    fun should_confirmAndShowRefusal_when_deletingMine() {
        // Given
        rig.seedLibrary()
        var edited = 0
        val detail =
            ExerciseDetailViewModel(LANDMINE, rig.reads, flowOf(WeightUnit.KG)) { _, _ ->
                error("The exercise changed on another device. Open it again to see the change, then try again.")
            }.also { models += it }
        compose.setContent {
            ExerciseDetailScreen(
                detail,
                { _, _ -> null },
                onBack = {},
                onEdit = { edited++ },
                onDeleted = {},
                onProgress = {},
            )
        }
        compose.awaitText("Landmine press")

        // When
        compose.onNodeWithContentDescription("More").performClick()
        clickable("Edit").performClick()
        compose.onNodeWithContentDescription("More").performClick()
        clickable("Delete…").performClick()

        // Then
        assertEquals(1, edited)
        compose.awaitText("Delete this exercise?")
        compose.onNodeWithText("This cannot be undone.").assertExists()
        clickable("Cancel").performClick()
        compose.onNodeWithText("Delete this exercise?").assertDoesNotExist()
        compose.onNodeWithContentDescription("More").performClick()
        clickable("Delete…").performClick()
        clickable("Yes, delete").performClick()
        compose.awaitText("The exercise changed on another device. Open it again to see the change, then try again.")
    }

    @Test
    fun should_enableSaveAndProtectTheDraft_when_thePhoneReconnects() {
        // Given
        val online = MutableStateFlow(false)
        val editor =
            ExerciseEditorViewModel(null, rig.reads, online, { _, _ -> }, { _, _, _ -> }).also { models += it }
        var left = 0
        compose.setContent { ExerciseEditorScreen(editor, { left++ }, {}) }

        // When
        compose.awaitText("New exercise")
        compose.awaitText(
            "Creating or changing an exercise needs a connection. In a session you can log it by name instead — that works offline.",
        )
        compose.onNodeWithText("Name").performTextInput("Landmine press")
        clickable("Save").assertIsNotEnabled()
        online.value = true

        // Then
        compose.await { runCatching { clickable("Save").assertIsEnabled() }.isSuccess }
        compose.onNodeWithText("KIND").assertExists()
        compose.onNodeWithText("DETAILS · OPTIONAL").assertExists()
        clickable("Cancel").performClick()
        compose.awaitText("Discard changes?")
        clickable("Discard").performClick()
        assertEquals(1, left)
    }

    @Test
    fun should_keepWebBoundsAndListSeparators_when_typingInTheEditor() {
        // Given
        val editor =
            ExerciseEditorViewModel(null, rig.reads, flowOf(true), { _, _ -> }, { _, _, _ -> }).also { models += it }
        compose.setContent { ExerciseEditorScreen(editor, {}, {}) }
        compose.awaitText("New exercise")
        clickable("Save").assertIsNotEnabled()

        // When: type beyond each single-line bound, then type multiline instructions
        val bounds =
            linkedMapOf(
                "Name" to 160,
                "Equipment" to 40,
                "Category" to 30,
                "Level" to 20,
                "Mechanic" to 20,
                "Force" to 20,
                "Primary muscles" to 400,
                "Secondary muscles" to 400,
            )
        for ((label, length) in bounds) {
            compose.onNodeWithText(label).performScrollTo().performTextReplacement("x".repeat(length + 1))
        }
        val instructions = "Lower, then lift.\n\n" + "Step by step.\n".repeat(40)
        compose.onNodeWithText("Instructions").performScrollTo().performTextReplacement(instructions)

        // Then: each single-line field uses its web limit and Instructions preserves its commas and lines
        val draft = checkNotNull(editor.draft)
        assertEquals(
            bounds.values.toList(),
            listOf(
                draft.name,
                draft.equipment,
                draft.category,
                draft.level,
                draft.mechanic,
                draft.force,
                draft.primaryMuscles,
                draft.secondaryMuscles,
            ).map(String::length),
        )
        assertEquals(instructions, draft.instructions)
        compose.onNodeWithText("Separate with commas.").assertExists()
        compose.onNodeWithText("One step per line.").assertExists()
    }
}
