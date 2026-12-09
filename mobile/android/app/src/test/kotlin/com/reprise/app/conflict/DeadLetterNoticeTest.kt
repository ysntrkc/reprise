package com.reprise.app.conflict

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.inMemoryDb
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeadLetterNoticeTest {
    @get:Rule val compose = createComposeRule()
    private val db = inMemoryDb()

    @After
    fun tearDown() = db.close()

    private fun letter(
        type: String,
        detail: String,
    ) = runBlocking {
        db.deadLetters().insert(DeadLetterEntity(0, type, "e1", "MALFORMED", detail, "2026-11-15T10:00:00Z"))
    }

    @Test
    fun should_warnTheWorkIsOnlyHere_when_theServerRefusedAChangeForGood() {
        // Given
        letter("WORKOUT_SESSION", "The server refused this session.")

        // When
        compose.setContent { DeadLetterNotice(db.deadLetters()) }

        // Then
        compose.awaitText("1 change could not be saved to the server.")
        compose.onNodeWithText("The server refused this session.").assertExists()
        compose.onNodeWithText("Workout session").assertExists()
        compose.onNodeWithText("They are only on this device, and they will not be sent again.").assertExists()
    }

    @Test
    fun should_removeTheRecord_when_theUserDiscardsIt() {
        // Given
        letter("ROUTINE", "Refused.")
        compose.setContent { DeadLetterNotice(db.deadLetters()) }
        compose.awaitText("Refused.")

        // When
        compose.onNodeWithText("Discard permanently — this change will not be saved or retried").performClick()

        // Then
        compose.await { runBlocking { db.deadLetters().all().isEmpty() } }
        compose.await { compose.onAllNodesWithText("Refused.").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_sayTheServerStillHasIt_when_aPulledChangeCouldNotBeRead() {
        // Given
        letter("UNKNOWN", "An unrecognised change.")

        // When
        compose.setContent { DeadLetterNotice(db.deadLetters()) }

        // Then
        compose.awaitText("1 change could not be read on this device.")
        compose.onNodeWithText("A change the app did not recognise").assertExists()
        compose.onNodeWithText("Dismiss — the server still has this change").assertExists()
        assertTrue(
            compose.onAllNodesWithText("1 change could not be saved to the server.").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun should_showNothing_when_nothingWasRefused() {
        // When
        compose.setContent { DeadLetterNotice(db.deadLetters()) }
        compose.waitForIdle()

        // Then
        assertTrue(compose.onAllNodesWithText("could not", substring = true).fetchSemanticsNodes().isEmpty())
    }
}
