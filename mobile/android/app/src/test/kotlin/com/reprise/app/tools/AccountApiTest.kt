package com.reprise.app.tools

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountApiTest : ToolApiFixture() {
    private val api = AccountApi(client, online)

    @Test
    fun should_useTheDeletionRoute_when_requestingAndCancelling() =
        runTest {
            // Given
            val scheduledFor = "2026-12-25T12:00:00Z"
            reply("""{"deletionScheduledFor":"$scheduledFor"}""")
            reply(status = 204)

            // When
            val result = api.requestDeletion("test-password")
            api.cancelDeletion()

            // Then
            assertEquals(scheduledFor, result.deletionScheduledFor)
            val body = checkNotNull(request("POST", "/account/deletion").body)
            assertTrue(body.utf8() == """{"currentPassword":"test-password"}""")
            assertEquals(0L, request("DELETE", "/account/deletion").bodySize)
        }

    @Test
    fun should_surfaceTheProblem_when_thePasswordIsIncorrect() =
        runTest {
            // Given
            reply("""{"code":"CURRENT_PASSWORD_INCORRECT","detail":"Current password is incorrect"}""", 403)

            // When / Then
            val refusal = assertProblem(403, "Current password is incorrect") { api.requestDeletion("test-password") }
            assertEquals("CURRENT_PASSWORD_INCORRECT", refusal.problem.code)
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false

            // When / Then
            assertOffline("Requesting deletion needs a connection") { api.requestDeletion("test-password") }
            assertOffline("Cancelling deletion needs a connection") { api.cancelDeletion() }
        }
}
