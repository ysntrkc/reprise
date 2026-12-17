package com.reprise.app.data.sync

import com.reprise.app.data.db.mutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

/** Port of `web/src/db/sync.push.test.ts`, case for case. */
@RunWith(RobolectricTestRunner::class)
class PushTest {
    private val rig = SyncRig()
    private val db = rig.db
    private val engine get() = rig.engine

    @After
    fun tearDown() = rig.close()

    private suspend fun queueRoutine(id: String) =
        rig.outbox.enqueue(mutation(id, baseVersion = 1, name = "routine $id"))

    private suspend fun queued() = db.outbox().allOrdered()

    @Test
    fun should_clearTheQueue_when_everyMutationIsApplied() =
        runTest {
            // Given
            queueRoutine("r1")
            queueRoutine("r2")
            rig.pushAnswer(applied = listOf("r1", "r2"))

            // When
            val outcome = engine.push(NOW)

            // Then
            assertEquals(2, outcome.applied)
            assertTrue(queued().isEmpty())
        }

    @Test
    fun should_sendTheMutationEnvelope_when_pushing() =
        runTest {
            // Given
            rig.outbox.enqueue(mutation("r1", baseVersion = null))
            rig.outbox.enqueue(mutation("r2", operation = SyncOperation.DELETE, name = null))
            rig.pushAnswer(applied = listOf("r1", "r2"))

            // When
            engine.push(NOW)

            // Then: a create says baseVersion null out loud, and a DELETE carries no payload
            val body = rig.pushBodies().single()
            assertNotNull(body["clientId"])
            val (create, delete) = body.getValue("mutations").jsonArray.map { it.jsonObject }
            assertEquals(JsonNull, create["baseVersion"])
            assertEquals("UPSERT", create["operation"]!!.jsonPrimitive.content)
            assertNotNull(create["payload"])
            assertNotNull(create["mutationId"])
            assertNotNull(delete["mutationId"])
            assertFalse(delete.containsKey("payload"))
            assertEquals("2026-08-26T10:00:00Z", delete["clientUpdatedAt"]!!.jsonPrimitive.content)
        }

    @Test
    fun should_raiseAConflictAndStopResending_when_theServerReportsAVersionMismatch() =
        runTest {
            // Given
            queueRoutine("r1")
            rig.pushAnswer(conflicts = listOf(conflict("r1", "VERSION_MISMATCH")))

            // When
            val outcome = engine.push(NOW)

            // Then
            assertEquals(1, outcome.conflicts)
            assertTrue(queued().isEmpty())
            val raised = db.conflicts().get("ROUTINE", "r1")!!
            assertEquals("VERSION_MISMATCH", raised.reason)
            assertEquals(3, raised.serverVersion)
        }

    @Test
    fun should_clearAppliedRowsAndCreateConflicts_when_someMutationsApplyAndSomeFail() =
        runTest {
            // Given
            queueRoutine("r1")
            queueRoutine("r2")
            queueRoutine("r3")
            rig.pushAnswer(
                applied = listOf("r1"),
                conflicts =
                    listOf(
                        conflict("r2", "VERSION_MISMATCH"),
                        conflict("r3", "FORBIDDEN", serverVersion = null, serverPayload = null),
                    ),
            )

            // When
            engine.push(NOW)

            // Then
            assertTrue(queued().isEmpty())
            assertNotNull(db.conflicts().get("ROUTINE", "r2"))
            assertEquals(
                "r3",
                db
                    .deadLetters()
                    .all()
                    .single()
                    .entityId,
            )
        }

    @Test
    fun should_sendNoMoreThanTheBatchCap_when_theQueueIsLarger() =
        runTest {
            // Given: a 501st mutation makes the whole batch a 400 and strands the queue
            (0..PUSH_BATCH_LIMIT).forEach {
                rig.outbox.enqueue(
                    mutation("r$it", baseVersion = null, queuedAt = "2026-08-26T10:00:00.%04dZ".format(it)),
                )
            }
            rig.pushAnswer()

            // When
            engine.push(NOW)

            // Then
            assertEquals(
                500,
                rig
                    .pushBodies()
                    .single()
                    .getValue("mutations")
                    .jsonArray.size,
            )
        }

    @Test
    fun should_leaveTheNewerEditQueued_when_theUserSavesAgainDuringAPush() =
        runTest {
            // Given: the second save merges into the row on the wire
            queueRoutine("r1")
            rig.pushAnswer(applied = listOf("r1"))
            rig.gatePath = "/sync/push"

            // When
            val pushing = async(Dispatchers.IO) { engine.push(NOW) }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }
            rig.outbox.enqueue(
                mutation("r1", baseVersion = 1, name = "saved again", clientUpdatedAt = "2026-08-26T10:00:30Z"),
            )
            rig.release.countDown()
            pushing.await()

            // Then: acknowledging the first must not delete the second
            val row = queued().single()
            assertTrue(row.payload!!.contains("saved again"))
        }

    @Test
    fun should_keepTheDeleteQueued_when_theRowIsDeletedWhileItsCreateIsInFlight() =
        runTest {
            // Given
            rig.outbox.enqueue(mutation("r9", baseVersion = null))
            rig.pushAnswer(applied = listOf("r9"))
            rig.gatePath = "/sync/push"

            // When: the user deletes the row while its create is on the wire
            val pushing = async(Dispatchers.IO) { engine.push(NOW) }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }
            rig.outbox.enqueue(mutation("r9", operation = SyncOperation.DELETE, baseVersion = 0, name = null))
            rig.release.countDown()
            pushing.await()

            // Then: a DELETE is queued rather than both sides dropped
            assertEquals("DELETE", queued().single().operation)
        }

    @Test
    fun should_leaveTheUnacknowledgedMutationQueued_when_theServerAppliesOnlyOneOfTwo() =
        runTest {
            // Given
            queueRoutine("r1")
            queueRoutine("r2")
            rig.pushAnswer(applied = listOf("r1"))

            // When
            val outcome = engine.push(NOW)

            // Then
            assertEquals(1, outcome.applied)
            val row = queued().single()
            assertEquals("r2", row.entityId)
            assertTrue(row.payload!!.contains("routine r2"))
        }

    @Test
    fun should_sendNothing_when_theQueueIsEmpty() =
        runTest {
            // Given / When: an empty `mutations` array is itself a 400
            val outcome = engine.push(NOW)

            // Then
            assertEquals(0, outcome.applied)
            assertTrue(rig.requests.isEmpty())
        }

    // --- run

    @Test
    fun should_pushBeforeItPulls_when_bothHaveWorkToDo() =
        runTest {
            // Given
            queueRoutine("r1")
            rig.pushAnswer(applied = listOf("r1")).page()

            // When
            engine.run()

            // Then
            assertTrue(rig.requests[0].path!!.endsWith("/sync/push"))
            assertTrue(rig.requests[1].path!!.contains("/sync/pull"))
        }

    @Test
    fun should_refuseASecondRun_when_oneIsAlreadyInProgress() =
        runTest {
            // Given: overlapping runs push the same rows twice and race on the cursor
            rig.page()
            rig.gatePath = "/sync/pull"

            // When
            val first = async(Dispatchers.IO) { engine.run() }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }
            val second = engine.run()
            rig.release.countDown()

            // Then
            assertNull(second)
            assertNotNull(first.await())
        }

    @Test
    fun should_letTheNextRunStart_when_aRunThrows() =
        runTest {
            // Given: a server that fails every pull
            rig.failPull(503)

            // When
            val first = runCatching { engine.run() }
            val second = runCatching { engine.run() }

            // Then: the second run started and failed the same way, rather than being declined
            assertTrue(first.isFailure)
            assertTrue(second.exceptionOrNull() != null)
            assertEquals(4, rig.pullRequests().size)
        }

    @Test
    fun should_reuseTheDeviceId_on_subsequentPushes() =
        runTest {
            // Given
            queueRoutine("r1")
            rig.pushAnswer(applied = listOf("r1")).pushAnswer(applied = listOf("r2"))

            // When
            engine.push(NOW)
            queueRoutine("r2")
            engine.push(NOW)

            // Then
            val (first, second) = rig.pushBodies().map { it.getValue("clientId").jsonPrimitive.content }
            assertTrue(first.isNotEmpty())
            assertEquals(first, second)
        }
}
