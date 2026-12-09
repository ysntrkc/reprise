package com.reprise.app.reminder

import com.reprise.app.tools.ToolApiFixture
import com.reprise.core.api.model.ReminderRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderApiTest : ToolApiFixture() {
    private val api = ReminderApi(client, online)
    private val draft = ReminderRequest(listOf(1, 3), "18:00", "Europe/Istanbul")

    @Test
    fun should_useTheReminderRoutes_when_readingAndChangingTheSchedule() =
        runTest {
            // Given
            reply("[$EXISTING]")
            reply(ENABLED, 201)
            reply(ENABLED)
            reply(status = 204)

            // When
            val listed = api.list().single()
            val created = api.create(draft)
            val updated = api.update("r/1", ReminderRequest(enabled = true))
            api.delete("r/1")

            // Then
            assertEquals("r/1", listed.id)
            assertEquals(listed.id, created.id)
            assertEquals(true, created.enabled)
            assertEquals(created, updated)
            assertEquals(0L, request("GET", ROUTE).bodySize)
            assertJson(
                "POST",
                ROUTE,
                """{"daysOfWeek":[1,3],"timeOfDay":"18:00","timeZone":"Europe/Istanbul","enabled":true}""",
            )
            assertJson("PATCH", "$ROUTE/r%2F1", ENABLE_PATCH)
            assertEquals(0L, request("DELETE", "$ROUTE/r%2F1").bodySize)
        }

    @Test
    fun should_readBrowserSummariesAndRemoveTheChosenSubscription_when_online() =
        runTest {
            // Given
            reply("[${CHROME.replace("b1", "b/1")},$FIREFOX]")
            reply(status = 204)

            // When
            val listed = api.listSubscriptions()
            api.deleteSubscription("b/1")

            // Then
            assertEquals(listOf("b/1", "b2"), listed.map { it.id })
            assertEquals("Chrome · Android", listed.first().label)
            assertEquals("2026-11-03T12:00:00Z", listed.first().createdAt)
            assertEquals("2026-12-07T12:00:00Z", listed.first().lastSuccessAt)
            assertEquals(null, listed.last().lastSuccessAt)
            assertEquals(0L, request("GET", SUBSCRIPTIONS_ROUTE).bodySize)
            assertEquals(0L, request("DELETE", "$SUBSCRIPTIONS_ROUTE/b%2F1").bodySize)
        }

    @Test
    fun should_enableOnlyTheExistingSchedule_when_createConflicts() =
        runTest {
            // Given
            reply("""{"detail":"Reminder already exists"}""", 409)
            reply("[$EXISTING]")
            reply(ENABLED)

            // When
            val reused = api.create(draft)

            // Then
            request("POST", ROUTE)
            request("GET", ROUTE)
            assertJson("PATCH", "$ROUTE/r%2F1", ENABLE_PATCH)
            assertEquals(listOf(5), reused.daysOfWeek)
            assertEquals("08:00", reused.timeOfDay)
            assertEquals("Europe/London", reused.timeZone)
            assertEquals(true, reused.enabled)
        }

    @Test
    fun should_keepTheOriginalConflict_when_theListIsEmpty() =
        runTest {
            // Given
            reply("""{"code":"CONFLICT","detail":"Reminder already exists"}""", 409)
            reply("[]")

            // When
            val conflict = assertProblem(409, "Reminder already exists") { api.create(draft) }

            // Then
            assertEquals("CONFLICT", conflict.problem.code)
            assertEquals(2, requestCount)
        }

    @Test
    fun should_surfaceTheProblemWithoutListing_when_createFailsWithAnotherStatus() =
        runTest {
            // Given
            reply("""{"detail":"Check the reminder schedule"}""", 422)

            // When
            assertProblem(422, "Check the reminder schedule") { api.create(draft) }

            // Then
            assertEquals(1, requestCount)
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false

            // When / Then
            val message = "Reminder changes need a connection"
            assertOffline(message) { api.list() }
            assertOffline(message) { api.create(draft) }
            assertOffline(message) { api.update("r/1", ReminderRequest(enabled = true)) }
            assertOffline(message) { api.delete("r/1") }
            assertOffline(message) { api.listSubscriptions() }
            assertOffline(message) { api.deleteSubscription("b1") }
        }

    @Test
    fun should_readTheAccountsTimeZone_when_creatingTheFirstReminder() =
        runTest {
            // Given
            reply("""{"id":"u1","timezone":"Europe/Istanbul"}""")
            reply("""{"id":"u1"}""")

            // When
            val zone = api.accountTimeZone()
            val none = api.accountTimeZone()

            // Then
            assertEquals("Europe/Istanbul", zone)
            assertEquals(null, none)
            assertEquals(0L, request("GET", "/users/me").bodySize)
        }

    @Test
    fun should_sendNoRequest_when_theTimeZoneIsAskedOffline() =
        runTest {
            // Given
            online.value = false

            // When / Then
            assertOffline("Reminder changes need a connection") { api.accountTimeZone() }
        }

    private companion object {
        const val ROUTE = "/notifications/reminders"
        const val ENABLE_PATCH = """{"enabled":true}"""
        const val EXISTING =
            """{"id":"r/1","daysOfWeek":[5],"timeOfDay":"08:00","timeZone":"Europe/London","enabled":false}"""
        val ENABLED = EXISTING.replace("false", "true")
    }
}
