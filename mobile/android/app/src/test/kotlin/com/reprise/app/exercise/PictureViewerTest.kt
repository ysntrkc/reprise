package com.reprise.app.exercise

import android.graphics.Bitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.exercise.CatalogueExercise
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PictureViewerTest {
    @get:Rule val compose = createComposeRule()

    private fun show(
        source: String,
        vararg paths: String,
    ) {
        val exercise =
            CatalogueExercise(
                id = "squat",
                name = "Barbell squat",
                source = source,
                imagePaths = paths.toList(),
                version = 1,
            )
        compose.setContent { ExercisePictures(exercise) { _, _ -> Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888) } }
        compose.await { runCatching { picture(paths.size).assertExists() }.isSuccess }
    }

    private fun picture(position: Int) =
        compose.onNode(
            hasContentDescription("Barbell squat, position $position") and
                SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick),
        )

    @Test
    fun should_openTheViewerAtTheTappedPicture_when_tappingTheSecondPicture() {
        // Given
        show(FREE, "Squat/0.jpg", "Squat/1.jpg")
        picture(2)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(
                SemanticsMatcher("opens full screen") {
                    it.config[SemanticsActions.OnClick].label ==
                        "Open full screen"
                },
            )

        // When
        picture(2).performClick()

        // Then: the viewer opens at that picture and names the exercise and its source
        compose.awaitText("2 of 2 · From free-exercise-db")
        compose.onNodeWithText("Barbell squat").assertExists()
        assertEquals(2, compose.onAllNodesWithTag(PICTURE_DOT).fetchSemanticsNodes().size)
        compose.onNodeWithText("Swipe for the next picture. Back or swipe down closes.").assertExists()

        // When: close it
        compose.onNodeWithContentDescription("Close").performClick()

        // Then
        compose.onNodeWithText("2 of 2 · From free-exercise-db").assertDoesNotExist()
        compose.onNodeWithTag(PICTURE_VIEWER).assertDoesNotExist()
    }

    @Test
    fun should_countTheNextPicture_when_swipingInTheViewer() {
        // Given
        show(FREE, "Squat/0.jpg", "Squat/1.jpg")
        picture(1).performClick()
        compose.awaitText("1 of 2 · From free-exercise-db")

        // When
        compose.onNodeWithTag(PICTURE_VIEWER).performTouchInput { swipeLeft() }

        // Then
        compose.awaitText("2 of 2 · From free-exercise-db")
    }

    @Test
    fun should_closeTheViewer_when_swipingDown() {
        // Given
        show(FREE, "Squat/0.jpg", "Squat/1.jpg")
        picture(1).performClick()
        compose.awaitText("1 of 2 · From free-exercise-db")

        // When
        compose.onNodeWithTag(PICTURE_VIEWER).performTouchInput { swipeDown() }

        // Then
        compose.await { compose.onAllNodesWithTag(PICTURE_VIEWER).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_showNoDotsNoSwipeHintAndNoSource_when_aWgerExerciseHasOnePicture() {
        // Given
        show("WGER", "Squat/0.jpg")

        // When
        picture(1).performClick()

        // Then
        compose.awaitText("1 of 1")
        compose.onNodeWithText("1 of 1 · From free-exercise-db").assertDoesNotExist()
        assertEquals(0, compose.onAllNodesWithTag(PICTURE_DOT).fetchSemanticsNodes().size)
        compose.onNodeWithText("Back or swipe down closes.").assertExists()
        compose.onNodeWithText("Swipe for the next picture. Back or swipe down closes.").assertDoesNotExist()
    }

    @Test
    fun should_countOnlyLoadedPictures_when_oneFailsToLoad() {
        // Given: the first of three pictures fails
        val exercise =
            CatalogueExercise(
                id = "squat",
                name = "Barbell squat",
                source = FREE,
                imagePaths = listOf("Squat/0.jpg", "Squat/1.jpg", "Squat/2.jpg"),
                version = 1,
            )
        compose.setContent {
            ExercisePictures(exercise) { path, _ ->
                if (path.endsWith("0.jpg")) null else Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            }
        }
        compose.await { runCatching { picture(3).assertExists() }.isSuccess }

        // When
        picture(3).performClick()

        // Then
        compose.awaitText("2 of 2 · From free-exercise-db")
    }

    private companion object {
        const val FREE = "FREE_EXERCISE_DB"
    }
}
