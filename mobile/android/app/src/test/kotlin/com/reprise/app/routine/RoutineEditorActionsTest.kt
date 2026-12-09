package com.reprise.app.routine

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoutineEditorActionsTest {
    @get:Rule val compose = createComposeRule()
    private val rig = RoutineEditorRig()
    private lateinit var dispatcher: OnBackPressedDispatcher
    private var left = false
    private var copy: String? = null
    private var shared: String? = null

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_openTheCopyAndKeepTheOriginalDraft_when_duplicating() {
        // Given
        rig.nextId = "00000000-0000-7000-8000-0000000000a2"
        val editor = show()
        compose.runOnIdle { editor.setName("Work in progress") }

        // When
        menu("Duplicate")

        // Then
        compose.await { copy != null }
        assertNotEquals(ROUTINE, copy)
        assertEquals("Pull A (copy)", rig.stored(copy!!)?.name)
        assertEquals("Work in progress", runBlocking { rig.drafts.read(ROUTINE) }?.values?.name)
    }

    @Test
    fun should_delegateSharing_when_online() {
        // Given
        show()

        // When
        menu("Share")

        // Then
        assertEquals(ROUTINE, shared)
    }

    @Test
    fun should_disableShareButAllowDeletion_when_offline() {
        // Given
        val editor = show(online = false)
        compose.runOnIdle { editor.setDescription("Local changes") }
        compose.await { runBlocking { rig.drafts.read(ROUTINE) } != null }

        // When
        compose.onNodeWithContentDescription("More").performClick()

        // Then
        compose.onNodeWithText("Share").assertIsNotEnabled()
        compose.onNodeWithText("Sharing needs a connection").assertExists()

        // When
        compose.onNodeWithText("Delete…").performClick()
        compose.onNodeWithText("Delete this routine?").assertExists()
        compose.onNodeWithText("Sessions you logged from Pull A stay in History.").assertExists()
        compose.onNodeWithText("Cancel").performClick()

        // Then
        assertFalse(left)
        assertEquals("Pull A", rig.stored(ROUTINE)?.name)
        assertEquals("Local changes", runBlocking { rig.drafts.read(ROUTINE) }?.values?.description)

        // When
        menu("Delete…")
        compose.onNodeWithText("Delete routine").performClick()

        // Then
        compose.await { left }
        assertNull(rig.stored(ROUTINE))
        assertEquals(SyncOperation.DELETE, rig.pending()?.operation)
        assertNull(runBlocking { rig.drafts.read(ROUTINE) })
    }

    @Test
    fun should_archiveAndUnarchiveInTheDraft_when_editing() {
        // Given
        val editor = show()

        // When
        menu("Archive")

        // Then
        assertEquals(true, editor.draft?.archived)
        assertEquals(false, rig.stored(ROUTINE)?.archived == true)

        // When / Then
        menu("Unarchive")
        assertEquals(false, editor.draft?.archived)
        assertFalse(editor.dirty)
    }

    @Test
    fun should_hideTheMoreMenu_when_creating() {
        // Given / When
        show(id = null)

        // Then
        compose.onNodeWithContentDescription("More").assertDoesNotExist()
    }

    @Test
    fun should_restoreTheOriginalVersion_when_theRoutineChanged() {
        // Given
        runBlocking { rig.drafts.write(ROUTINE, RoutineDraft("Restored"), 1) }
        val editor = show()

        // When
        compose.onNodeWithText("Restore unsaved changes?").assertExists()
        compose
            .onNodeWithText(
                "The routine changed since these edits. Saving the restored draft will check its original version.",
            ).assertExists()
        compose.onNodeWithText("Restore").performClick()
        compose.awaitText("Restored")

        // Then
        assertEquals(1, editor.basedOnVersion)
        assertEquals("Restored", editor.draft?.name)
    }

    @Test
    fun should_clearTheStoredDraftButStayInTheEditor_when_restoreIsDiscarded() {
        // Given
        runBlocking { rig.drafts.write(ROUTINE, RoutineDraft("Restored"), 2) }
        val editor = show()

        // When
        compose.onNodeWithText("Restore unsaved changes?").assertExists()
        compose.onNodeWithText("Discard").performClick()

        // Then
        compose.await { editor.pendingDraft == null }
        assertNull(runBlocking { rig.drafts.read(ROUTINE) })
        assertEquals("Pull A", editor.draft?.name)
        assertFalse(left)
    }

    @Test
    fun should_keepEditsUntilDiscardIsConfirmed_when_backIsUsed() {
        // Given
        val editor = show()
        compose.runOnIdle { editor.setName("Pull B") }

        // When
        compose.onNodeWithContentDescription("Back to Train").performClick()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Your edits to Pull A have not been saved.").assertExists()
        compose.onNodeWithText("Keep editing").performClick()

        // Then
        assertFalse(left)
        assertEquals("Pull B", editor.draft?.name)

        // When
        compose.runOnIdle {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(50f, 0f, 0.5f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackCancelled()
        }
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.runOnIdle {
            dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            dispatcher.dispatchOnBackProgressed(BackEventCompat(50f, 0f, 0.5f, BackEventCompat.EDGE_LEFT))
            dispatcher.onBackPressed()
        }
        compose.awaitText("Discard changes?")
        compose.onNodeWithText("Discard").performClick()

        // Then
        compose.await { left }
        assertNull(runBlocking { rig.drafts.read(ROUTINE) })
        assertEquals("Pull A", rig.stored(ROUTINE)?.name)
    }

    private fun show(
        id: String? = ROUTINE,
        online: Boolean = true,
    ): RoutineEditorViewModel {
        rig.seed(RoutineDraft("Pull A"))
        val editor = rig.editor(id = id)
        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            RoutineEditorScreen(
                editor,
                onBack = { left = true },
                online = online,
                onDuplicate = { copy = it },
                onShare = { shared = it },
            )
        }
        compose.await { editor.draft != null }
        return editor
    }

    private fun menu(action: String) {
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText(action).performClick()
    }
}
