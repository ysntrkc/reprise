package com.reprise.app.tools

import com.reprise.core.api.model.CreateInviteRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteApiTest : ToolApiFixture() {
    private val api = InviteApi(client, online)
    private val draft = CreateInviteRequest(email = "gym@example.test", expiresInDays = 7)

    @Test
    fun should_useTheInviteRoutes_when_listingCreatingAndRevoking() =
        runTest {
            // Given
            reply("""[{"id":"i/1","email":"gym@example.test"}]""")
            reply("""{"id":"i/1","code":"test-invite"}""", 201)
            reply(status = 204)

            // When
            val listed = api.list().single()
            val created = api.create(draft)
            api.revoke("i/1")

            // Then
            assertEquals("i/1", listed.id)
            assertEquals("gym@example.test", listed.email)
            assertEquals(listed.id, created.id)
            assertTrue(created.code == "test-invite")
            assertEquals(0L, request("GET", "/invites").bodySize)
            assertJson("POST", "/invites", """{"email":"gym@example.test","expiresInDays":7}""")
            assertEquals(0L, request("DELETE", "/invites/i%2F1").bodySize)
        }

    @Test
    fun should_surfaceTheProblem_when_invitingIsForbidden() =
        runTest {
            // Given
            reply("""{"detail":"Only an administrator can invite"}""", 403)

            // When / Then
            assertProblem(403, "Only an administrator can invite") { api.create(draft) }
        }

    @Test
    fun should_keepTheSecretOutOfTheException_when_theCreateResponseIsMalformed() =
        runTest {
            // Given
            val secret = "fixture-secret"
            reply("""{"code":{"value":"$secret"}}""", 201)

            // When
            val failure = runCatching { api.create(draft) }.exceptionOrNull()

            // Then
            assertTrue(failure is IllegalStateException)
            assertTrue(secret !in checkNotNull(failure).stackTraceToString())
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false

            // When / Then
            assertOffline("The invite list needs a connection.") { api.list() }
            assertOffline("Invites need a connection.") { api.create(draft) }
            assertOffline("Invites need a connection.") { api.revoke("i/1") }
        }
}
