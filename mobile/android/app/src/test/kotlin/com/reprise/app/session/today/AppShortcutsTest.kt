package com.reprise.app.session.today

import android.content.Context
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.reprise.app.auth.await
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.rest.EXTRA_SESSION
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val PUSH = "00000000-0000-7000-8000-0000000000a1"
private const val OPEN = "00000000-0000-7000-8000-000000000500"

/** Frame 25's long-press shortcuts: Resume while a session is open, Empty session always. */
@RunWith(RobolectricTestRunner::class)
class AppShortcutsTest {
    @get:Rule val compose =
        androidx.compose.ui.test.junit4.v2
            .createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = inMemoryDb()
    private val scope = CoroutineScope(Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun seed(
        type: String,
        id: String,
        data: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-11-14T10:00:00Z", null, data))) }

    private fun session(status: String) =
        seed(
            "WORKOUT_SESSION",
            OPEN,
            """{"performedOn":"2026-11-14","status":"$status","routineId":"$PUSH","startedAt":"2026-11-14T15:00:00Z",
            "version":1,"exercises":[]}""",
        )

    private fun shortcuts() = ShortcutManagerCompat.getDynamicShortcuts(context).sortedBy { it.rank }

    private fun labels() = shortcuts().map { it.shortLabel.toString() }

    private fun watch() = scope.launch { AppShortcuts(context, MirrorReads(db.mirror())).watch() }

    @Test
    fun should_offerOnlyAnEmptySession_when_noneIsOpen() {
        // When
        watch()

        // Then
        compose.await { labels() == listOf("Empty session") }
        assertEquals(ACTION_EMPTY_SESSION, shortcuts().single().intent.action)
    }

    @Test
    fun should_offerToResumeIt_when_aSessionIsOpen() {
        // Given
        seed("ROUTINE", PUSH, """{"name":"Push A","exercises":[],"version":1}""")
        session("DRAFT")

        // When
        watch()

        // Then: Resume first, naming the routine and opening that session
        compose.await { labels() == listOf("Resume Push A", "Empty session") }
        assertEquals(OPEN, shortcuts().first().intent.getStringExtra(EXTRA_SESSION))
    }

    @Test
    fun should_followTheSession_when_itStartsAndCompletes() {
        // Given
        watch()
        compose.await { labels() == listOf("Empty session") }

        // When: an empty session starts
        session("DRAFT")

        // Then
        compose.await { labels() == listOf("Resume session", "Empty session") }

        // When: it completes
        session("COMPLETED")

        // Then
        compose.await { labels() == listOf("Empty session") }
    }
}
