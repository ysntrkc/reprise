package com.reprise.app.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

/** Port of `web/src/db/sync.pullAfterWrite.test.ts`. */
@RunWith(RobolectricTestRunner::class)
class PullAfterWriteTest {
    private val rig = SyncRig()
    private val engine get() = rig.engine

    @After
    fun tearDown() = rig.close()

    private suspend fun meta() = rig.db.meta().get(SYNC_META_KEY)

    @Test
    fun should_pullTheMirror_when_theSyncMutexIsFree() =
        runTest {
            // Given
            rig.page(nextCursor = "C1")

            // When
            engine.pullAfterWrite()

            // Then
            assertEquals("C1", meta()!!.cursor)
        }

    @Test
    fun should_waitForTheInFlightRunThenPullAgain_when_theMutexIsHeldAtFirst() =
        runTest {
            // Given: a run already holds the mutex, its pull held open on the server
            rig.page(nextCursor = "POLL").page(nextCursor = "OURS")
            rig.gatePath = "/sync/pull"
            val inFlight = async(Dispatchers.IO) { engine.run() }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }

            // When: the write's pull starts while the mutex is held, then the other run completes
            val pending = async(Dispatchers.IO) { engine.pullAfterWrite() }
            // Long enough for it to meet the held mutex, which is the case under test.
            withContext(Dispatchers.IO) { Thread.sleep(300) }
            rig.release.countDown()
            inFlight.await()
            pending.await()

            // Then: it took its own turn once the mutex cleared
            assertEquals(2, rig.pullRequests().size)
            assertEquals("OURS", meta()!!.cursor)
        }

    @Test
    fun should_recordTheFailureAndReturn_when_thePullFails() =
        runTest {
            // Given: the write already succeeded, so this is never the write's failure
            rig.failPull(503)

            // When: returns, never throws
            engine.pullAfterWrite()

            // Then: and the failure is visible
            assertNotNull(meta()!!.lastSyncError)
            assertNotNull(meta()!!.lastSyncFailedAt)
        }

    @Test
    fun should_reportRunningOnlyWhileARunHoldsTheMutex_when_aSyncRuns() =
        runTest {
            // Given: a run whose pull is held open on the server
            rig.page(nextCursor = "C1")
            rig.gatePath = "/sync/pull"
            assertEquals(false, engine.running.value)

            // When
            val inFlight = async(Dispatchers.IO) { engine.run() }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }

            // Then: the home screen's progress bar shows only while work is happening
            assertEquals(true, engine.running.value)
            rig.release.countDown()
            inFlight.await()
            assertEquals(false, engine.running.value)
        }

    @Test
    fun should_stopReportingRunning_when_theRunFails() =
        runTest {
            // Given
            rig.failPull(503)

            // When
            runCatching { engine.run() }

            // Then
            assertEquals(false, engine.running.value)
        }
}
