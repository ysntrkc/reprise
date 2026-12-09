package com.reprise.app.tools

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class GrantApiTest : ToolApiFixture() {
    private val api = GrantApi(client, online)

    @Test
    fun should_useTheGrantRoutes_when_listingAndRevoking() =
        runTest {
            // Given
            reply("""[{"id":"g/1","clientName":"Assistant"}]""")
            reply(status = 204)

            // When
            val listed = api.list().single()
            api.revoke("g/1")

            // Then
            assertEquals("g/1", listed.id)
            assertEquals("Assistant", listed.clientName)
            assertEquals(0L, request("GET", "/oauth/grants").bodySize)
            assertEquals(0L, request("DELETE", "/oauth/grants/g%2F1").bodySize)
        }

    @Test
    fun should_surfaceTheProblem_when_revocationIsRefused() =
        runTest {
            // Given
            reply("""{"detail":"Grant not found"}""", 404)

            // When / Then
            assertProblem(404, "Grant not found") { api.revoke("g/1") }
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false

            // When / Then
            assertOffline("The list of assistants needs a connection.") { api.list() }
            assertOffline("Connecting an assistant needs a connection") { api.revoke("g/1") }
        }
}
