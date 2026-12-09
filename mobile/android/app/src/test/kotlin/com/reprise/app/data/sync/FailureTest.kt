package com.reprise.app.data.sync

import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.mutation
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Port of `web/src/db/sync.failure.test.ts`, plus the offline cases of plan Task 7 step 3. */
@RunWith(RobolectricTestRunner::class)
class FailureTest {
    private val rig = SyncRig()
    private val db = rig.db
    private val engine get() = rig.engine

    @After
    fun tearDown() = rig.close()

    private suspend fun meta() = db.meta().get(SYNC_META_KEY)

    @Test
    fun should_storeTheReasonAndTheInstant_when_aSyncFails() =
        runTest {
            // Given / When
            engine.recordFailure("Failed to fetch", "2026-08-28T10:00:00Z")

            // Then
            assertEquals("2026-08-28T10:00:00Z", meta()!!.lastSyncFailedAt)
            assertEquals("Failed to fetch", meta()!!.lastSyncError)
        }

    @Test
    fun should_keepTheCursor_when_recordingAFailure() =
        runTest {
            // Given
            db.meta().put(
                MetaEntity(
                    key = SYNC_META_KEY,
                    cursor = "abc",
                    lastPulledAt = "2026-08-28T09:00:00Z",
                    serverTimeOffsetMs = 12,
                ),
            )

            // When
            engine.recordFailure("Failed to fetch", "2026-08-28T10:00:00Z")

            // Then
            assertEquals("abc", meta()!!.cursor)
            assertEquals(12L, meta()!!.serverTimeOffsetMs)
        }

    @Test
    fun should_clearThePreviousFailure_when_clearFailureRuns() =
        runTest {
            // Given: recorded, not retained
            engine.recordFailure("Failed to fetch", "2026-08-28T10:00:00Z")

            // When
            engine.clearFailure()

            // Then
            assertNull(meta()!!.lastSyncFailedAt)
            assertNull(meta()!!.lastSyncError)
        }

    @Test
    fun should_clearTheRecordedFailure_when_aLaterRunSucceeds() =
        runTest {
            // Given
            db.meta().put(
                MetaEntity(
                    key = SYNC_META_KEY,
                    lastSyncFailedAt = "2026-08-28T10:00:00Z",
                    lastSyncError = "Failed to fetch",
                ),
            )
            rig.page()

            // When
            engine.run()

            // Then
            assertNull(meta()!!.lastSyncFailedAt)
            assertNull(meta()!!.lastSyncError)
            assertNotNull(meta()!!.lastPulledAt)
        }

    @Test
    fun should_leaveTheBatchQueuedAndFail_when_theNetworkDropsMidPush() =
        runTest {
            // Given: the server goes away while the push is on the wire
            rig.outbox.enqueue(mutation("r1"))
            rig.server.shutdown()

            // When
            val outcome = runCatching { engine.run() }

            // Then
            assertTrue(outcome.isFailure)
            assertEquals(
                "r1",
                db
                    .outbox()
                    .allOrdered()
                    .single()
                    .entityId,
            )
        }

    @Test
    fun should_sendTheBatchOnce_when_theNextRunSucceeds() =
        runTest {
            // Given: a push whose answer never arrived (a 503, never retried for a write)
            rig.outbox.enqueue(mutation("r1"))
            rig.failPush(503).pushAnswer(applied = listOf("r1")).page()
            assertTrue(runCatching { engine.run() }.isFailure)

            // When
            engine.run()

            // Then: two push requests in total, the second clearing the queue
            assertEquals(2, rig.pushBodies().size)
            assertTrue(db.outbox().allOrdered().isEmpty())
        }
}
