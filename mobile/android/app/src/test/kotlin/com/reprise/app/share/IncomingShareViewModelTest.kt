package com.reprise.app.share

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.reprise.app.auth.await
import com.reprise.app.data.db.stop
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class IncomingShareViewModelTest {
    @get:Rule val compose = createComposeRule()
    private val rig = ShareRig()
    private var pull: suspend () -> Unit = {}
    private val model = IncomingShareViewModel(rig.api, rig.online) { pull() }
    private val answered = mutableListOf<String>()
    private val added = mutableListOf<String>()

    @After
    fun tearDown() {
        model.stop()
        rig.close()
    }

    @Test
    fun should_refuseAnInvalidPasteWithoutSendingAnything_when_openIsTapped() {
        // Given
        model.openPaste()

        // When
        model.paste("https://reprise.test/share/short")
        model.respond(true, answered::add, added::add)
        compose.waitForIdle()

        // Then
        assertSame(ShareDestination.Paste, model.destination)
        assertTrue(model.refusedPaste)
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_allowOneAcceptAndHandOffTheCopy_when_thePullFinishes() {
        // Given
        val pulling = CompletableDeferred<Unit>()
        val finishPull = CompletableDeferred<Unit>()
        pull = {
            pulling.complete(Unit)
            finishPull.await()
        }
        rig.reply("""{"routineName":"Shared routine"}""")
        model.openLink(rig.token)
        compose.await { model.preview != null }
        rig.reply("""{"routineId":"server-copy"}""")

        // When: repeat taps and close while the write's pull is still in progress.
        model.respond(true, answered::add, added::add)
        compose.await { pulling.isCompleted }
        model.respond(true, answered::add, added::add)
        model.close()

        // Then
        assertTrue(model.busy)
        assertTrue(added.isEmpty())
        assertEquals(listOf("GET", "POST"), rig.requests.map { it.method })
        finishPull.complete(Unit)
        compose.await { !model.busy }
        assertEquals(listOf("server-copy"), added)
        assertTrue(answered.isEmpty())
        assertNull(model.destination)
    }

    @Test
    fun should_reportTheRefusalAndHideTheToken_when_theServerEchoesTheRequestPath() {
        // Given
        rig.reply("""{"routineName":"Shared routine"}""")
        model.openLink(rig.token)
        compose.await { model.preview != null }
        rig.reply("""{"detail":"Could not open /share/${rig.token}."}""", code = 422)

        // When
        model.respond(true, answered::add, added::add)
        compose.await { !model.busy }

        // Then
        assertEquals("Could not open /share/[redacted].", model.error)
        assertFalse(model.unavailable)
        assertTrue(added.isEmpty())
        assertEquals("Shared routine", model.preview?.routineName)
    }

    @Test
    fun should_removeAnInboxRowAndReportItsRefusal_when_itBecomesUnavailableDuringDecline() {
        // Given
        rig.reply("""{"routineName":"Shared routine"}""")
        model.openIncoming("inbox-item")
        compose.await { model.preview != null }
        rig.reply("""{"detail":"Share not found."}""", code = 404)

        // When
        model.respond(false, answered::add, added::add)
        compose.await { !model.busy }

        // Then
        assertTrue(model.unavailable)
        assertEquals("Share not found.", model.error)
        assertEquals(listOf("inbox-item"), answered)
        assertTrue(added.isEmpty())
    }
}
