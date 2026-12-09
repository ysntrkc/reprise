package com.reprise.app.settings

import com.reprise.app.tools.GrantApi
import com.reprise.app.tools.InviteApi
import com.reprise.app.tools.TokenApi
import com.reprise.app.tools.ToolApiFixture
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Instant

/** The three counts Settings' More rows show, each read on its own so one failure hides only itself. */
class MoreReadsTest : ToolApiFixture() {
    private val reads =
        MoreReads(TokenApi(client, online), GrantApi(client, online), InviteApi(client, online)) {
            Instant.parse("2026-11-26T12:00:00Z")
        }

    private companion object {
        const val TOKENS = """[{"id":"t1"},{"id":"t2"}]"""
        const val GRANTS = """[{"id":"g1"}]"""
        const val INVITES =
            """[
                {"id":"i1","expiresAt":"2026-12-01T00:00:00Z"},
                {"id":"i2","acceptedAt":"2026-11-01T00:00:00Z","expiresAt":"2026-12-01T00:00:00Z"},
                {"id":"i3","expiresAt":"2026-11-01T00:00:00Z"},
                {"id":"i4"}
            ]"""
    }

    @Test
    fun should_countTokensAssistantsAndPendingInvites_when_anAdministratorIsOnline() =
        runTest {
            // Given
            reply(TOKENS)
            reply(GRANTS)
            reply(INVITES)

            // When
            val counts = reads.read(admin = true)

            // Then: an accepted or expired invite is not pending
            assertEquals(MoreCounts(tokens = 2, assistants = 1, pendingInvites = 2), counts)
            request("GET", "/api-tokens")
            request("GET", "/oauth/grants")
            request("GET", "/invites")
        }

    @Test
    fun should_notAskForInvites_when_notAnAdministrator() =
        runTest {
            // Given
            reply(TOKENS)
            reply(GRANTS)

            // When
            val counts = reads.read(admin = false)

            // Then
            assertEquals(MoreCounts(tokens = 2, assistants = 1, pendingInvites = null), counts)
            assertEquals(2, requestCount)
        }

    @Test
    fun should_hideOnlyTheCountThatFailed_when_oneReadIsRefused() =
        runTest {
            // Given
            reply(TOKENS)
            reply("""{"detail":"No"}""", 403)
            reply(INVITES)

            // When
            val counts = reads.read(admin = true)

            // Then
            assertEquals(MoreCounts(tokens = 2, assistants = null, pendingInvites = 2), counts)
        }

    @Test
    fun should_readNothing_when_offline() =
        runTest {
            // Given
            online.value = false

            // When
            val counts = reads.read(admin = true)

            // Then
            assertEquals(MoreCounts(), counts)
            assertEquals(0, requestCount)
        }
}
