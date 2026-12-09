package com.reprise.app.exercise

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.reprise.app.AppContainer
import com.reprise.app.RepriseRoot
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.place.PlacesRig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class ExerciseNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val rig = PlacesRig()
    private val isTab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
        rig.close()
    }

    @Test
    fun should_openDetailsAndEditorsFullScreen_when_browsingFromTheThirdTab() {
        // Given
        rig.seed("EXERCISE", "landmine", """{"name":"Landmine press","ownerId":"me","version":2}""")
        val context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val tokens = MemoryTokenStore()
        runBlocking { tokens.write(StoredTokens("a", "r")) }
        val container =
            AppContainer(
                context = context,
                db = rig.db,
                tokens = tokens,
                baseUrl = "https://example.invalid/api/v1",
                cacheDir = context.cacheDir,
                workManager = WorkManager.getInstance(context),
                online = MutableStateFlow(false),
            )
        compose.setContent { RepriseRoot(container, "0.1.0") }
        compose.awaitText("Empty session")

        // When: open the third tab
        val tabs =
            compose.onAllNodes(isTab).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }
        assertEquals(listOf("Train", "History", "Exercises", "Stats", "Settings"), tabs)
        val exercises = compose.onNode(isTab and hasText("Exercises"))
        exercises.performClick()
        compose.awaitText("Landmine press")
        compose.onNode(hasText("Landmine press") and hasClickAction()).performClick()

        // Then: detail and edit are full screen, and both return along the same path
        compose.awaitText("Logged as")
        exercises.assertDoesNotExist()
        // A slow runner can still be composing the menu and the editor: wait for exactly one node each time.
        compose.await { compose.onAllNodesWithContentDescription("More").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithContentDescription("More").performClick()
        compose.await { compose.onAllNodesWithText("Edit").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Edit exercise")
        compose.await { compose.onAllNodesWithText("Cancel").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Cancel").performClick()
        compose.awaitText("Logged as")
        compose.onNodeWithContentDescription("Back to exercises").performClick()
        compose.await { runCatching { exercises.assertIsSelected() }.isSuccess }

        // And New opens the empty editor
        compose.onNodeWithText("New").performClick()
        compose.awaitText("New exercise")
        exercises.assertDoesNotExist()
    }
}
