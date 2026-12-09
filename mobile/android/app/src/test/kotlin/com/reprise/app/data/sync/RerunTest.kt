package com.reprise.app.data.sync

import com.reprise.app.data.db.mutation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

/** A request that arrives while a run is in flight is not dropped: the running run goes again. */
@RunWith(RobolectricTestRunner::class)
class RerunTest {
    private val rig = SyncRig()
    private val engine get() = rig.engine

    @After
    fun tearDown() = rig.close()

    private fun pushedIds() =
        rig.pushBodies().flatMap { body ->
            body["mutations"]!!.jsonArray.map { it.jsonObject["entityId"]!!.jsonPrimitive.content }
        }

    @Test
    fun should_pushAWriteQueuedMidRun_when_aSecondRunIsAskedForWhileOneIsInProgress() =
        runTest {
            // Given: a run that has already taken its (empty) batch and is pulling
            rig.page()
            rig.pushAnswer(applied = listOf("r1"))
            rig.gatePath = "/sync/pull"
            val first = async(Dispatchers.IO) { engine.run() }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }

            // When: a write lands and its sync request meets the held mutex
            rig.outbox.enqueue(mutation("r1", baseVersion = 1, name = "routine r1"))
            val second = engine.run()
            rig.release.countDown()
            first.await()

            // Then: the second request was folded into the running one, which went again
            assertNull(second)
            assertEquals(listOf("r1"), pushedIds())
            assertTrue(
                rig.db
                    .outbox()
                    .allOrdered()
                    .isEmpty(),
            )
            assertEquals(2, rig.pullRequests().size)
        }

    @Test
    fun should_runAgain_when_aRunIsRequestedWithoutCallingRun() =
        runTest {
            // Given: "Sync now" while a worker runs never reaches run(): WorkManager keeps the running one
            rig.page()
            rig.pushAnswer(applied = listOf("r1"))
            rig.gatePath = "/sync/pull"
            val first = async(Dispatchers.IO) { engine.run() }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }

            // When
            rig.outbox.enqueue(mutation("r1", baseVersion = 1, name = "routine r1"))
            engine.requestRun()
            rig.release.countDown()
            first.await()

            // Then
            assertEquals(listOf("r1"), pushedIds())
        }

    @Test
    fun should_runOnce_when_nothingIsRequestedDuringTheRun() =
        runTest {
            // Given
            rig.page()

            // When
            engine.run()

            // Then: no spurious second pass
            assertEquals(1, rig.pullRequests().size)
        }

    @Test
    fun should_notRunTwice_when_aRequestPrecedesTheRun() =
        runTest {
            // Given: the request that scheduled this very run
            rig.page()
            engine.requestRun()

            // When
            engine.run()

            // Then: the run itself answers the request
            assertEquals(1, rig.pullRequests().size)
        }
}
