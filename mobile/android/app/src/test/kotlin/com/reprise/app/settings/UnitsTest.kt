package com.reprise.app.settings

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class UnitsTest {
    private val server = MockWebServer().apply { start() }
    private val db: RepriseDatabase = inMemoryDb()
    private val prefs = Preferences(db.prefs())
    private val online = MutableStateFlow(true)
    private val api = ApiClient(server.url("/api/v1").toString().trimEnd('/'), MemoryTokenStore(StoredTokens("t", "r")))
    private val units = Units(api, prefs, online)

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    private fun answer(body: String) = server.enqueue(MockResponse().setResponseCode(200).setBody(body))

    @Test
    fun should_takeTheAccountsUnit_when_theProfileIsRead() =
        runTest {
            // Given
            answer("""{"id":"u","email":"a@b.c","unitSystem":"IMPERIAL"}""")
            answer("""{"id":"u","email":"a@b.c"}""")
            answer("""{"id":"u","email":"a@b.c","unitSystem":"METRIC"}""")

            // When / Then: IMPERIAL is lb; no field keeps what is known; METRIC is kg
            units.refresh()
            assertEquals(WeightUnit.LB, prefs.unit.first())
            units.refresh()
            assertEquals(WeightUnit.LB, prefs.unit.first())
            units.refresh()
            assertEquals(WeightUnit.KG, prefs.unit.first())
            assertEquals("/api/v1/users/me", server.takeRequest().path)
        }

    @Test
    fun should_publishTheDeletionScheduleAlongsideTheUnit_when_theProfileIsRead() =
        runTest {
            // Given
            val scheduledFor = "2026-12-25T12:00:00Z"
            answer("""{"unitSystem":"IMPERIAL","deletionScheduledFor":"$scheduledFor"}""")
            answer("""{"unitSystem":"METRIC","deletionScheduledFor":null}""")
            answer("""{"deletionScheduledFor":"$scheduledFor"}""")
            answer("{}")

            // When / Then
            units.refresh()
            assertEquals(scheduledFor, units.deletionScheduledFor.value)
            assertEquals(WeightUnit.LB, prefs.unit.first())
            units.refresh()
            assertEquals(null, units.deletionScheduledFor.value)
            assertEquals(WeightUnit.KG, prefs.unit.first())
            units.refresh()
            assertEquals(scheduledFor, units.deletionScheduledFor.value)
            units.refresh()
            assertEquals(null, units.deletionScheduledFor.value)
            assertEquals(4, server.requestCount)
            repeat(4) {
                val request = server.takeRequest()
                assertEquals("GET", request.method)
                assertEquals("/api/v1/users/me", request.path)
            }
        }

    @Test
    fun should_knowTheRoleOnlyFromTheLastProfile_when_theProfileIsReadAndTheSessionCleared() =
        runTest {
            // Given
            answer("""{"role":"ADMIN"}""")
            answer("""{"role":"USER"}""")
            answer("""{"unitSystem":"METRIC"}""")
            answer("""{"role":"ADMIN"}""")

            // When / Then: ADMIN is an administrator; USER and no role are not
            assertEquals(false, units.isAdmin.value)
            units.refresh()
            assertEquals(true, units.isAdmin.value)
            units.refresh()
            assertEquals(false, units.isAdmin.value)
            units.refresh()
            assertEquals(false, units.isAdmin.value)

            // And: signing out forgets it
            units.refresh()
            assertEquals(true, units.isAdmin.value)
            units.clearDeletionSchedule()
            assertEquals(false, units.isAdmin.value)
        }

    @Test
    fun should_clearTheHeldDeletionSchedule_when_theSessionIsCleared() =
        runTest {
            // Given
            answer("""{"deletionScheduledFor":"2026-12-25T12:00:00Z"}""")
            units.refresh()
            assertEquals("2026-12-25T12:00:00Z", units.deletionScheduledFor.value)

            // When
            units.clearDeletionSchedule()

            // Then
            assertEquals(null, units.deletionScheduledFor.value)
            assertEquals(1, server.requestCount)
        }

    @Test
    fun should_discardThePreviousProfile_when_aProfileReadFinishesAfterSessionClear() =
        runTest {
            // Given
            val started = CompletableDeferred<Unit>()
            val respond = CountDownLatch(1)
            val http =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        started.complete(Unit)
                        check(respond.await(5, TimeUnit.SECONDS))
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"role":"ADMIN","deletionScheduledFor":"2026-12-25T12:00:00Z"}""".toResponseBody())
                            .build()
                    }.build()
            val client = ApiClient("https://reprise.test/api/v1", MemoryTokenStore(), http)
            val profile = Units(client, prefs, online)
            val pending = async { profile.refresh() }

            // When
            try {
                started.await()
                profile.clearDeletionSchedule()
            } finally {
                respond.countDown()
            }
            pending.await()

            // Then
            assertEquals(null, profile.deletionScheduledFor.value)
            assertEquals(false, profile.isAdmin.value)
        }

    @Test
    fun should_patchTheAccountThenKeepTheUnit_when_changedOnline() =
        runTest {
            // Given
            answer("""{"id":"u","email":"a@b.c","unitSystem":"IMPERIAL"}""")

            // When
            units.change(WeightUnit.LB)

            // Then
            val request = server.takeRequest()
            assertEquals("PATCH", request.method)
            assertEquals("""{"unitSystem":"IMPERIAL"}""", request.body.readUtf8())
            assertEquals(WeightUnit.LB, prefs.unit.first())

            // And back to kilograms
            answer("""{"id":"u","email":"a@b.c","unitSystem":"METRIC"}""")
            units.change(WeightUnit.KG)
            assertEquals("""{"unitSystem":"METRIC"}""", server.takeRequest().body.readUtf8())
            assertEquals(WeightUnit.KG, prefs.unit.first())
        }

    @Test
    fun should_refuseWithoutARequest_when_changedOffline() =
        runTest {
            // Given
            online.value = false

            // When
            try {
                units.change(WeightUnit.LB)
                fail("expected a refusal")
            } catch (e: OfflineException) {
                // Then: the PWA's wording, nothing sent, nothing changed
                assertEquals("Needs a connection", e.message)
            }
            assertEquals(0, server.requestCount)
            assertEquals(WeightUnit.KG, prefs.unit.first())
        }
}
