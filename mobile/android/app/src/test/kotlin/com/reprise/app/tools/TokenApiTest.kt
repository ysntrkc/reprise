package com.reprise.app.tools

import com.reprise.core.api.model.CreateApiTokenRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenApiTest : ToolApiFixture() {
    private val api = TokenApi(client, online)
    private val draft = CreateApiTokenRequest("Gym", setOf(CreateApiTokenRequest.Scopes.SESSIONS_COLON_READ), 7)

    @Test
    fun should_useTheTokenRoutes_when_listingCreatingAndRevoking() =
        runTest {
            // Given
            reply("""[{"id":"t/1","futureField":true}]""")
            reply("""{"id":"t/1","token":"test-token"}""", 201)
            reply(status = 204)

            // When
            val listed = api.list().single()
            val created = api.create(draft)
            api.revoke("t/1")

            // Then
            assertEquals("t/1", listed.id)
            assertEquals(listed.id, created.id)
            assertTrue(created.token == "test-token")
            assertEquals(0L, request("GET", "/api-tokens").bodySize)
            assertJson("POST", "/api-tokens", """{"name":"Gym","scopes":["sessions:read"],"expiresInDays":7}""")
            assertEquals(0L, request("DELETE", "/api-tokens/t%2F1").bodySize)
        }

    @Test
    fun should_surfaceTheProblem_when_creationIsRefused() =
        runTest {
            // Given
            reply("""{"detail":"Too many tokens"}""", 422)

            // When / Then
            assertProblem(422, "Too many tokens") { api.create(draft) }
        }

    @Test
    fun should_keepTheSecretOutOfTheException_when_theCreateResponseIsMalformed() =
        runTest {
            // Given
            val secret = "fixture-secret"
            reply("""{"token":{"value":"$secret"}}""", 201)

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
            assertOffline("The token list needs a connection.") { api.list() }
            assertOffline("API token changes need a connection") { api.create(draft) }
            assertOffline("API token changes need a connection") { api.revoke("t/1") }
        }
}
