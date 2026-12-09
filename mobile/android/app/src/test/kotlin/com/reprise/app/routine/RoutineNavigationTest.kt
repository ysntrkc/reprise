package com.reprise.app.routine

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.session.screen.exercise
import com.reprise.app.session.screen.session
import com.reprise.app.session.screen.set
import com.reprise.app.session.screen.uuid
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.encodeSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class RoutineNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val db = inMemoryDb()
    private val online = MutableStateFlow(false)
    private val routineIdForTest = uuid(801)

    @After
    fun tearDown() {
        WorkManagerTestInitHelper.closeWorkDatabase()
        db.close()
    }

    @Test
    fun should_createAndReopenTheEditorFromTrain_when_offline() {
        // Given
        show()

        // When
        compose.onNodeWithText("New routine").performClick()
        compose.awaitText("Name")
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("Pull A")
        compose.onNodeWithText("Save").performClick()
        openEditor()

        // Then
        compose.onNode(hasSetTextAction() and hasText("Pull A")).assertExists()
        compose.onNodeWithContentDescription("Back to Train").assertExists()
    }

    @Test
    fun should_openTheRoutineEditorWithItsNotice_when_savingACompletedSessionOffline() {
        // Given
        seedSession()
        show()
        openSession()

        // When
        compose.onNodeWithText("Save as routine").performScrollTo().performClick()
        compose.onNodeWithText("1 EXERCISE").assertExists()
        compose.onNodeWithText("4 × 5 · rest 3:00").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Name")).performTextReplacement("From history")
        compose.onNodeWithText("Save routine").performClick()

        // Then
        compose.awaitText("Saved from your session on Sat 14 Nov. Check the targets, then use it from Train.")
        compose.onNode(hasSetTextAction() and hasText("From history")).assertExists()
        compose
            .onNodeWithText(
                "No weights or hold times came from the session. Open an exercise to add them.",
            ).assertExists()
        val pending = runBlocking { db.outbox().allOrdered() }.single()
        assertEquals("ROUTINE", pending.entityType)
        assertTrue(pending.payload.orEmpty().contains("From history"))
    }

    @Test
    fun should_previewAndApplyTheChanges_when_updatingTheFollowedRoutine() {
        // Given
        seedRoutine()
        seedSession(routineIdForTest)
        runBlocking { RoutineDraftStore(db.prefs()).write(routineIdForTest, RoutineDraft("My edits"), 2) }
        show()
        openSession()

        // When
        compose.onNodeWithText("Update Pull A").performScrollTo().performClick()

        // Then
        compose.awaitText("You have unsaved edits to Pull A from the routine editor. Updating discards them.")
        compose
            .onNodeWithText(
                "Pull A was changed after this session started. Updating replaces its exercise list with this session’s.",
            ).assertExists()
        compose.onNodeWithText("sets 3 → 4").assertExists()
        compose.onNodeWithText("New").assertExists()
        compose.onNodeWithText("REMOVED").assertExists()
        compose.onNodeWithText("Update routine").performClick()
        compose.awaitText("Updated from your session on Sat 14 Nov. Check the targets, then use it from Train.")
        compose.onNodeWithText("Restore unsaved changes?").assertDoesNotExist()
        assertEquals(2, runBlocking { db.outbox().get("ROUTINE", routineIdForTest) }?.baseVersion)
    }

    @Test
    fun should_openSharingFromTheEditor_when_online() {
        // Given
        seedRoutine()
        show()
        online.value = true
        openEditor()

        // When
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Share").performClick()

        // Then
        compose.awaitText("Share Pull A")
        compose.onNodeWithText("Send to a person").assertExists()
        compose.onNodeWithText("Create a link").assertExists()
        compose.onNodeWithText("Shared so far").assertExists()
    }

    @Test
    fun should_explainWhyItCannotUpdate_when_theSessionHasNoExercises() {
        // Given
        seedRoutine()
        seedSession(routineIdForTest, empty = true)
        show()
        openSession("Pull A")

        // When
        compose.onNodeWithText("Update Pull A").performScrollTo().performClick()

        // Then
        compose.onNodeWithText("This session has no exercises, so it cannot update Pull A.").assertExists()
        compose.onNodeWithText("Update routine").assertDoesNotExist()
    }

    @Test
    fun should_explainWhyThereIsNothingToUpdate_when_theSessionFollowedTheRoutineExactly() {
        // Given
        seedRoutine(matching = true)
        seedSession(routineIdForTest)
        show()
        openSession("Deadlift")

        // When
        compose.onNodeWithText("Update Pull A").performScrollTo().performClick()

        // Then
        compose.onNodeWithText("This session followed Pull A exactly. There is nothing to update.").assertExists()
        compose.onNodeWithText("Update routine").assertDoesNotExist()
    }

    private fun seedRoutine(matching: Boolean = false) =
        runBlocking {
            val sets = if (matching) 4 else 3
            val second = if (matching) "Curl" else "Row"
            val data = """{"name":"Pull A","version":2,"exercises":[
            {"id":"${uuid(
                100,
            )}","orderIndex":0,"customName":"Deadlift","targetSets":$sets,"targetReps":"5","targetRestSeconds":180},
            {"id":"${uuid(101)}","orderIndex":1,"customName":"$second","targetSets":${if (matching) 1 else 2}}
        ]}"""
            db.mirror().upsert(listOf(MirrorEntity("ROUTINE", routineIdForTest, "2026-11-14T16:00:00Z", null, data)))
        }

    private fun seedSession(
        routineId: String? = null,
        empty: Boolean = false,
    ) = runBlocking {
        val exercises =
            arrayOf(
                exercise(
                    1,
                    0,
                    List(4) { set(10 + it, it, reps = 5, completed = true, restSeconds = 180) },
                    customName = "Deadlift",
                ),
                exercise(2, 1, listOf(set(20, 0, reps = 8, completed = true)), customName = "Curl"),
            )
        val draft =
            session(
                *when {
                    empty -> emptyArray()
                    routineId == null -> exercises.take(1).toTypedArray()
                    else -> exercises
                },
                status = SessionStatus.COMPLETED,
                startedAt = "2026-11-14T14:00:00Z",
                routineId = routineId,
            ).copy(completedAt = "2026-11-14T15:00:00Z")
        db.mirror().upsert(
            listOf(
                MirrorEntity(
                    "WORKOUT_SESSION",
                    uuid(20),
                    "2026-11-14T15:00:00Z",
                    null,
                    encodeSession(draft).toString(),
                ),
            ),
        )
    }

    private fun openEditor() {
        compose.awaitText("Pull A")
        compose.onNodeWithText("Pull A").performClick()
        compose.awaitText("Edit")
        compose.onNodeWithText("Edit").performClick()
        compose.awaitText("Name")
    }

    private fun openSession(label: String = "Deadlift") {
        compose.onAllNodesWithText("History")[0].performClick()
        compose.await { compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(label, substring = true).performClick()
        compose.await { compose.onNodeWithContentDescription("Back to History").isDisplayed() }
    }

    private fun show() {
        val context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val tokens = MemoryTokenStore()
        runBlocking {
            tokens.write(StoredTokens("access", "refresh"))
            db.meta().put(MetaEntity(key = SYNC_META_KEY, lastUserId = "athlete", userEmail = "athlete@example.com"))
        }
        val container =
            AppContainer(
                context = context,
                db = db,
                tokens = tokens,
                baseUrl = "https://reprise.test/api/v1",
                cacheDir = context.cacheDir,
                workManager = WorkManager.getInstance(context),
                online = online,
            )
        compose.setContent { RepriseRoot(container, versionName = "0.1.0") }
        compose.awaitText("New routine")
    }
}
