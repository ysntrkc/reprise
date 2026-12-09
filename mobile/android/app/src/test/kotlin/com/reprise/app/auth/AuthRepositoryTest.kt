package com.reprise.app.auth

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.PrefEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.mutation
import com.reprise.app.data.sync.SYNC_META_KEY
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AuthRepositoryTest {
    private val db = inMemoryDb()
    private val outbox = OutboxRepository(db)
    private val server = MockWebServer()
    private val tokens = MemoryTokenStore()
    private var syncsStarted = 0

    /** How many queued changes were still on the phone when sync was stopped. */
    private var queuedWhenSyncStopped: Int? = null

    /** Stands in for the sync engine's lock: held while a run is in flight. */
    private val syncLock = Mutex()
    private val repository =
        AuthRepository(
            db = db,
            api = ApiClient(server.url("/api/v1").toString().trimEnd('/'), tokens),
            tokens = tokens,
            onSignedIn = { syncsStarted++ },
            stopSync = { queuedWhenSyncStopped = runBlocking { db.outbox().allOrdered().size } },
            whileSyncIdle = { block -> syncLock.withLock { block() } },
        )

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    private fun pair(userId: String?) =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
            buildJsonObject {
                put("accessToken", "access-$userId")
                put("refreshToken", "refresh-$userId")
                put("expiresIn", 900)
                putJsonObject("user") {
                    if (userId != null) put("id", userId)
                    put("email", "$userId@example.com")
                    put("displayName", "Sam")
                }
            }.toString(),
        )

    private fun rememberedUser(id: String) =
        runBlocking { db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C9", lastUserId = id)) }

    private fun seedTrainingData() =
        runBlocking {
            db.mirror().upsert(listOf(MirrorEntity("ROUTINE", "r9", "2026-08-26T09:00:00Z", null, "{}")))
            outbox.enqueue(mutation(entityId = "r1"))
            db.conflicts().put(ConflictEntity("ROUTINE", "r2", "VERSION_MISMATCH", "UPSERT", 3, null, null, "now"))
            db.deadLetters().insert(
                DeadLetterEntity(entityType = "ROUTINE", entityId = "r3", reason = "X", detail = "d", raisedAt = "now"),
            )
        }

    @Test
    fun should_storeThePairAndStartASync_when_signInSucceeds() {
        // Given
        server.enqueue(pair("u1"))

        // When
        runBlocking { repository.signIn("ana@example.com", "correct horse battery") }

        // Then
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/login", request.path)
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("ana@example.com", sent["email"]!!.jsonPrimitive.content)
        assertEquals("correct horse battery", sent["password"]!!.jsonPrimitive.content)
        assertEquals(StoredTokens("access-u1", "refresh-u1"), runBlocking { tokens.read() })
        val meta = runBlocking { db.meta().get(SYNC_META_KEY) }!!
        assertEquals("u1", meta.lastUserId)
        // Home's initial, and the address change password signs in again with
        assertEquals("u1@example.com", meta.userEmail)
        assertEquals("Sam", meta.userDisplayName)
        assertEquals(1, syncsStarted)
    }

    @Test
    fun should_wipeEverythingFirst_when_aDifferentUserSignsIn() {
        // Given: another person's training history and unsent sets on this phone
        rememberedUser("u1")
        seedTrainingData()
        server.enqueue(pair("u2"))

        // When
        runBlocking { repository.signIn("bo@example.com", "another long password") }

        // Then: nothing of theirs is shown to, or pushed under, the new account
        runBlocking {
            assertNull(db.mirror().get("ROUTINE", "r9"))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(db.conflicts().get("ROUTINE", "r2"))
            assertTrue(db.deadLetters().all().isEmpty())
            val meta = db.meta().get(SYNC_META_KEY)!!
            assertNull(meta.cursor)
            assertEquals("u2", meta.lastUserId)
        }
    }

    @Test
    fun should_keepTheMirrorAndOutbox_when_theSameUserSignsInAgain() {
        // Given: a refresh was refused, and the gym's sets are still queued
        rememberedUser("u1")
        seedTrainingData()
        server.enqueue(pair("u1"))

        // When
        runBlocking { repository.signIn("ana@example.com", "correct horse battery") }

        // Then
        runBlocking {
            assertNotNull(db.mirror().get("ROUTINE", "r9"))
            assertEquals(1, db.outbox().allOrdered().size)
            assertEquals("C9", db.meta().get(SYNC_META_KEY)!!.cursor)
        }
    }

    @Test
    fun should_wipe_when_thisDeviceHasNoRememberedUser() {
        // Given: an unknown id on either side counts as a different person
        seedTrainingData()
        server.enqueue(pair("u1"))

        // When
        runBlocking { repository.signIn("ana@example.com", "correct horse battery") }

        // Then
        runBlocking { assertTrue(db.outbox().allOrdered().isEmpty()) }
    }

    @Test
    fun should_wipeAndRememberNobody_when_theServerSendsNoUserId() {
        // Given
        rememberedUser("u1")
        seedTrainingData()
        server.enqueue(pair(null))

        // When
        runBlocking { repository.signIn("ana@example.com", "correct horse battery") }

        // Then: no proof of identity is left for the next sign-in to match against
        runBlocking {
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(db.meta().get(SYNC_META_KEY)?.lastUserId)
        }
    }

    @Test
    fun should_wipe_when_neitherSideKnowsTheUser() {
        // Given: two unknowns are not a proof that they are the same person
        seedTrainingData()
        server.enqueue(pair(null))

        // When
        runBlocking { repository.signIn("ana@example.com", "correct horse battery") }

        // Then
        runBlocking { assertTrue(db.outbox().allOrdered().isEmpty()) }
    }

    @Test
    fun should_changeNothing_when_signInIsRefused() {
        // Given
        rememberedUser("u1")
        seedTrainingData()
        server.enqueue(
            MockResponse().setResponseCode(401).setHeader("Content-Type", "application/problem+json").setBody(
                """{"status":401,"title":"Unauthorized","detail":"Email or password is incorrect."}""",
            ),
        )

        // When
        val thrown = runCatching { runBlocking { repository.signIn("ana@example.com", "wrong") } }.exceptionOrNull()

        // Then
        assertEquals("Email or password is incorrect.", (thrown as ProblemException).problem.detail)
        assertNull(runBlocking { tokens.read() })
        assertEquals(1, runBlocking { db.outbox().allOrdered().size })
        assertEquals(0, syncsStarted)
    }

    @Test
    fun should_sendTheInviteAndProfile_when_registering() {
        // Given
        server.enqueue(pair("u3"))

        // When
        runBlocking { repository.register("cy@example.com", "twelve chars ok", "Cy", "INV-123") }

        // Then
        val request = server.takeRequest()
        assertEquals("/api/v1/auth/register", request.path)
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("cy@example.com", sent["email"]!!.jsonPrimitive.content)
        assertEquals("twelve chars ok", sent["password"]!!.jsonPrimitive.content)
        assertEquals("Cy", sent["displayName"]!!.jsonPrimitive.content)
        assertEquals("INV-123", sent["inviteCode"]!!.jsonPrimitive.content)
        assertEquals("u3", runBlocking { db.meta().get(SYNC_META_KEY) }!!.lastUserId)
        assertEquals(1, syncsStarted)
    }

    @Test
    fun should_postOnlyTheEmail_when_askingForAResetLink() {
        // Given
        server.enqueue(MockResponse().setResponseCode(204))

        // When
        runBlocking { repository.forgotPassword("ana@example.com") }

        // Then: nothing is stored and no sync starts; this is not a sign-in
        val request = server.takeRequest()
        assertEquals("/api/v1/auth/password/forgot", request.path)
        assertEquals(
            buildJsonObject { put("email", "ana@example.com") },
            Json.parseToJsonElement(request.body.readUtf8()),
        )
        assertNull(runBlocking { tokens.read() })
        assertFalse(syncsStarted > 0)
    }

    private fun signedInAs(id: String) {
        rememberedUser(id)
        runBlocking {
            db.meta().put(db.meta().get(SYNC_META_KEY)!!.copy(userEmail = "ana@example.com"))
            tokens.write(StoredTokens("access-0", "refresh-0"))
        }
    }

    /** Fails, rather than hangs, when a request never came. */
    private fun take() = server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS) ?: error("No request arrived")

    private fun json(request: okhttp3.mockwebserver.RecordedRequest) =
        Json.parseToJsonElement(request.body.readUtf8()).jsonObject

    @Test
    fun should_signInAgainWithTheNewPassword_when_theChangeIsAccepted() {
        // Given: the server ends every session on a change, this one included
        signedInAs("u1")
        seedTrainingData()
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(pair("u1"))

        // When
        runBlocking { repository.changePassword("old password!", "a brand new password") }

        // Then
        val change = take()
        assertEquals("PUT", change.method)
        assertEquals("/api/v1/users/me/password", change.path)
        assertEquals("Bearer access-0", change.getHeader("Authorization"))
        assertEquals(
            buildJsonObject {
                put("currentPassword", "old password!")
                put("newPassword", "a brand new password")
            },
            json(change),
        )
        val login = take()
        assertEquals("/api/v1/auth/login", login.path)
        val sent = json(login)
        assertEquals("ana@example.com", sent["email"]!!.jsonPrimitive.content)
        assertEquals("a brand new password", sent["password"]!!.jsonPrimitive.content)
        assertEquals(StoredTokens("access-u1", "refresh-u1"), runBlocking { tokens.read() })
        // The same person: the gym's queued sets stay
        assertEquals(1, runBlocking { db.outbox().allOrdered().size })
    }

    @Test
    fun should_stillSucceed_when_signingInAgainFails() {
        // Given
        signedInAs("u1")
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(503))

        // When: the password did change; the next request asks for the new one
        runBlocking { repository.changePassword("old password!", "a brand new password") }

        // Then
        assertEquals(2, server.requestCount)
    }

    @Test
    fun should_throwAndNotSignIn_when_theCurrentPasswordIsWrong() {
        // Given
        signedInAs("u1")
        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"status":403,"title":"Forbidden","detail":"Current password is incorrect.","traceId":"t"}""",
            ),
        )

        // When
        val thrown =
            runCatching {
                runBlocking { repository.changePassword("wrong", "a brand new password") }
            }.exceptionOrNull()

        // Then
        assertEquals(403, (thrown as ProblemException).problem.status)
        assertEquals(1, server.requestCount)
        assertEquals(StoredTokens("access-0", "refresh-0"), runBlocking { tokens.read() })
    }

    @Test
    fun should_revokeTheSessionThenForgetEverything_when_signingOut() {
        // Given
        signedInAs("u1")
        seedTrainingData()
        runBlocking { db.prefs().put(PrefEntity("routineDraft.r9", "{\"values\":{},\"basedOnVersion\":2}")) }
        server.enqueue(MockResponse().setResponseCode(204))

        // When
        runBlocking { repository.signOut() }

        // Then: the refresh family is revoked with the token this phone holds
        val logout = take()
        assertEquals("POST", logout.method)
        assertEquals("/api/v1/auth/logout", logout.path)
        assertEquals("Bearer access-0", logout.getHeader("Authorization"))
        assertEquals(buildJsonObject { put("refreshToken", "refresh-0") }, json(logout))
        // Sync stopped before the wipe, so no run can write the old account back afterwards
        assertEquals(1, queuedWhenSyncStopped)
        assertNothingLeft()
        assertNull(runBlocking { db.prefs().observe("routineDraft.r9").first() })
    }

    @Test
    fun should_stillForgetEverything_when_theServerIsUnreachable() {
        // Given: offline in the gym
        signedInAs("u1")
        seedTrainingData()
        server.shutdown()

        // When
        runBlocking { repository.signOut() }

        // Then
        assertNothingLeft()
    }

    @Test
    fun should_giveUpOnTheServerWithinFiveSeconds_when_itNeverAnswers() {
        // Given: a signal that connects and then carries nothing
        signedInAs("u1")
        seedTrainingData()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        // When
        val started = System.nanoTime()
        runBlocking { repository.signOut() }
        val tookMs = (System.nanoTime() - started) / 1_000_000

        // Then: the 30 s call timeout does not hold the user up
        assertTrue("Sign-out took $tookMs ms", tookMs < 8_000)
        assertNothingLeft()
    }

    @Test
    fun should_waitForARunningSync_before_deletingAnything() {
        // Given: a sync run is still writing when the user signs out
        signedInAs("u1")
        seedTrainingData()
        server.enqueue(MockResponse().setResponseCode(204))
        runBlocking { syncLock.lock() }

        // When
        val signingOut = CoroutineScope(Dispatchers.Default).launch { repository.signOut() }
        Thread.sleep(500)

        // Then: nothing is deleted under the run, so it cannot write the old account back afterwards
        assertNotNull(runBlocking { db.mirror().get("ROUTINE", "r9") })
        syncLock.unlock()
        runBlocking { signingOut.join() }
        assertNothingLeft()
    }

    private fun assertNothingLeft() =
        runBlocking {
            assertNull(tokens.read())
            assertNull(db.mirror().get("ROUTINE", "r9"))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(db.conflicts().get("ROUTINE", "r2"))
            assertTrue(db.deadLetters().all().isEmpty())
            assertNull(db.meta().get(SYNC_META_KEY))
        }
}
