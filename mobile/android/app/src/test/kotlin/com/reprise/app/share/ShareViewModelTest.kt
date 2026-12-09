package com.reprise.app.share

import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.reprise.app.auth.await
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareViewModelTest {
    @get:Rule val compose = createComposeRule()
    private val rig = ShareRig()
    private val model get() = rig.viewModel

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_offerOnlyTheNeutralReply_when_theEmailSendSucceeds() {
        // Given
        rig.reply(code = 204)
        model.open()
        model.changeEmail(" alex@example.test ")

        // When
        model.send()
        compose.await { !model.busy }

        // Then
        assertTrue(model.sent)
        assertEquals("", model.email)
        val request = rig.request()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/routines/routine/shares", request.url.encodedPath)
        assertEquals("""{"email":"alex@example.test"}""", request.bodyText())
        model.changeEmail("not-an-email")
        model.send()
        assertFalse(model.sent)
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_clearTheOneTimeLink_when_movingToHistoryOrClosing() {
        // Given
        rig.reply("""{"url":"/share/${rig.token}"}""")
        rig.reply("""{"items":[]}""")
        rig.reply("""{"url":"/share/${rig.token}"}""")
        model.open()
        model.changeMode(ShareMode.LINK)
        model.changeDays(1)

        // When
        model.create()
        compose.await { !model.busy }

        // Then
        assertEquals(rig.link, model.url)
        assertEquals("""{"link":{"reusable":false,"expiresInDays":1}}""", rig.request().bodyText())
        model.showHistory()
        compose.await { !model.busy }
        assertNull(model.url)
        model.exitHistory()
        model.create()
        compose.await { !model.busy }
        assertEquals(rig.link, model.url)
        model.close()
        model.open()
        assertNull(model.url)
        assertEquals(ShareMode.EMAIL, model.mode)
        assertEquals(7, model.days)
    }

    @Test
    fun should_refuseTheWriteWithoutContactingTheServer_when_offline() {
        // Given
        rig.online.value = false
        model.open()
        model.changeEmail("alex@example.test")

        // When
        model.send()
        compose.await { !model.busy }

        // Then
        assertEquals("Sharing needs a connection", model.error)
        assertFalse(model.sent)
        assertFalse(runBlocking { model.pending.first() })
        assertTrue(rig.requests.isEmpty())
    }

    @Test
    fun should_keepTheRevocationApplied_when_theSubsequentRefreshFails() {
        // Given
        rig.reply("""{"items":[{"id":"link-id","kind":"LINK","status":"PENDING"}]}""")
        rig.reply(code = 204)
        rig.reply("""{"status":429,"detail":"try later"}""", code = 429)
        model.open()
        model.showHistory()
        compose.await { !model.busy }

        // When
        model.revoke("link-id")
        compose.await { !model.busy }

        // Then
        assertEquals(
            "REVOKED",
            model.links
                .single()
                .status
                ?.name,
        )
        assertEquals("Too many shares today. Try again tomorrow.", model.error)
        model.revoke("link-id")
        assertEquals(listOf("GET", "DELETE", "GET"), rig.requests.map { it.method })
    }

    @Test
    fun should_reportTheMissingResult_when_theLinkResponseOmitsTheUrl() {
        // Given
        rig.reply("{}")
        model.open()
        model.changeMode(ShareMode.LINK)

        // When
        model.create()
        compose.await { !model.busy }

        // Then
        assertNull(model.url)
        assertEquals("The server did not return the share link.", model.error)
    }
}
