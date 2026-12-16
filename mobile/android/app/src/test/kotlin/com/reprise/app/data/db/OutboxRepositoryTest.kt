package com.reprise.app.data.db

import app.cash.turbine.test
import com.reprise.core.sync.MergeResult
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OutboxRepositoryTest {
    private lateinit var db: RepriseDatabase
    private lateinit var outbox: OutboxRepository

    @Before
    fun setUp() {
        db = inMemoryDb()
        outbox = OutboxRepository(db)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun should_storeTheWriteWithNoFlightMarker_when_nothingIsPending() =
        runTest {
            // Given / When
            outbox.enqueue(mutation())

            // Then
            val stored = outbox.pendingFor("ROUTINE", "r1")!!
            assertEquals(
                "first",
                stored.payload
                    .toString()
                    .substringAfter(":\"")
                    .substringBefore("\""),
            )
            assertNull(stored.inFlightSince)
        }

    @Test
    fun should_keepOnePendingMutationPerEntity_when_theSameRowIsEditedTwice() =
        runTest {
            // Given
            outbox.enqueue(mutation(baseVersion = 2, queuedAt = "2026-08-26T10:00:00Z", name = "first"))

            // When
            outbox.enqueue(mutation(baseVersion = 7, queuedAt = "2026-08-26T10:05:00Z", name = "second"))

            // Then: the later content, the earlier base version and place in the queue
            val stored = outbox.pendingFor("ROUTINE", "r1")!!
            assertEquals(2, stored.baseVersion)
            assertEquals("2026-08-26T10:00:00Z", stored.queuedAt)
            assertEquals(1, db.outbox().allOrdered().size)
            assertEquals(true, stored.payload.toString().contains("second"))
        }

    @Test
    fun should_dropTheQueueEntryAndTheLocalRow_when_aRowCreatedOfflineIsDeletedBeforeItSynced() =
        runTest {
            // Given
            db.mirror().upsert(listOf(MirrorEntity("ROUTINE", "r1", "2026-08-26T10:00:00Z", null, "{}")))
            outbox.enqueue(mutation(baseVersion = null))

            // When
            val result = outbox.enqueue(mutation(operation = SyncOperation.DELETE, baseVersion = null, name = null))

            // Then
            assertEquals(MergeResult.Drop, result)
            assertNull(outbox.pendingFor("ROUTINE", "r1"))
            assertNull(db.mirror().get("ROUTINE", "r1"))
        }

    @Test
    fun should_orderByQueuedAtWithWaitingRowsLast_when_takingABatch() =
        runTest {
            // Given: ids that sort opposite to their queue order, so only queuedAt can order them. A user
            // write always clears the waiting state, so it is set the way a push would.
            outbox.enqueue(mutation("c", queuedAt = "2026-08-26T10:03:00Z"))
            outbox.enqueue(mutation("a", queuedAt = "2026-08-26T10:02:00Z"))
            outbox.enqueue(mutation("z", queuedAt = "2026-08-26T10:01:00Z"))
            val waiting = db.outbox().get("ROUTINE", "a")!!
            db.outbox().put(waiting.copy(waitingOn = "UNRESOLVED_REFERENCE"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then: ready rows oldest first, then the waiting one
            assertEquals(listOf("z", "c", "a"), batch.map { it.entityId })
        }

    @Test
    fun should_takeTheParentFirst_when_itsStampHasNoFraction() =
        runTest {
            // Given
            outbox.enqueue(mutation("session", entityType = "WORKOUT_SESSION", queuedAt = "2026-11-25T12:00:00Z"))
            outbox.enqueue(mutation("entry", entityType = "SYMPTOM_ENTRY", queuedAt = "2026-11-25T12:00:00.001Z"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then
            assertEquals(listOf("session", "entry"), batch.map { it.entityId })
        }

    @Test
    fun should_orderByInstant_when_fractionLengthsDiffer() =
        runTest {
            // Given
            outbox.enqueue(mutation("later", queuedAt = "2026-11-25T12:00:00.001001Z"))
            outbox.enqueue(mutation("middle", queuedAt = "2026-11-25T12:00:00.001Z"))
            outbox.enqueue(mutation("earlier", queuedAt = "2026-11-25T12:00:00.000500Z"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then
            assertEquals(listOf("earlier", "middle", "later"), batch.map { it.entityId })
        }

    @Test
    fun should_takeReadyRowsFirst_when_waitingRowsAreOlder() =
        runTest {
            // Given
            val dao = db.outbox()
            dao.put(mutation("waiting-later", queuedAt = "2026-11-25T12:00:00.001Z", waitingOn = "parent").toEntity())
            dao.put(mutation("waiting-earlier", queuedAt = "2026-11-25T12:00:00Z", waitingOn = "parent").toEntity())
            outbox.enqueue(mutation("ready", queuedAt = "2026-11-25T12:00:01Z"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then
            assertEquals(listOf("ready", "waiting-earlier", "waiting-later"), batch.map { it.entityId })
        }

    @Test
    fun should_keepDaoOrder_when_queueStampsRepresentTheSameInstant() =
        runTest {
            // Given: the fractional stamp sorts first, then the identical stamps sort by entity ID.
            outbox.enqueue(mutation("b", queuedAt = "2026-11-25T12:00:00Z"))
            outbox.enqueue(mutation("a", queuedAt = "2026-11-25T12:00:00Z"))
            outbox.enqueue(mutation("z", queuedAt = "2026-11-25T12:00:00.000Z"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then
            assertEquals(listOf("z", "a", "b"), batch.map { it.entityId })
        }

    @Test
    fun should_keepMalformedStampsInDaoOrderAfterValidStamps_when_takingABatch() =
        runTest {
            // Given: malformed stamps sort before the valid stamp in the DAO.
            outbox.enqueue(mutation("a", queuedAt = "1-invalid"))
            outbox.enqueue(mutation("z", queuedAt = "0-invalid"))
            outbox.enqueue(mutation("valid", queuedAt = "2026-11-25T12:00:00Z"))

            // When
            val batch = outbox.takeBatch(limit = 10, inFlightSince = "push-1")

            // Then
            assertEquals(listOf("valid", "z", "a"), batch.map { it.entityId })
        }

    @Test
    fun should_stopAtTheLimit_when_moreAreQueuedThanTheBatchTakes() =
        runTest {
            // Given
            (1..5).forEach { outbox.enqueue(mutation("r$it", queuedAt = "2026-08-26T10:0$it:00Z")) }

            // When
            val batch = outbox.takeBatch(limit = 3, inFlightSince = "push-1")

            // Then: only what was sent is stamped as in flight
            assertEquals(listOf("r1", "r2", "r3"), batch.map { it.entityId })
            assertEquals("push-1", outbox.pendingFor("ROUTINE", "r3")!!.inFlightSince)
            assertNull(outbox.pendingFor("ROUTINE", "r4")!!.inFlightSince)
        }

    @Test
    fun should_recordEachStampOnce_when_aRowIsTakenRepeatedly() =
        runTest {
            // Given
            outbox.enqueue(mutation(clientUpdatedAt = "2026-08-26T10:00:00Z"))

            // When
            outbox.takeBatch(10, "push-1")
            val second = outbox.takeBatch(10, "push-2").single()

            // Then
            assertEquals(listOf("2026-08-26T10:00:00Z"), second.sentStamps)
            assertEquals("push-2", second.inFlightSince)
        }

    @Test
    fun should_sendANewIdOnlyForTheChangedPayload_when_aRetryFollowsAnEdit() =
        runTest {
            // Given: a push with no answer, then an edit with the same timestamp.
            outbox.enqueue(mutation(name = "first"))
            val first = outbox.takeBatch(10, "push-1").single()
            outbox.enqueue(mutation(name = "changed"))

            // When / Then: both writes keep their identities, including after a Room round trip.
            val second = outbox.takeBatch(10, "push-2").single()
            val retry = outbox.takeBatch(10, "push-3").single()
            assertNotNull(first.mutationId)
            assertNotNull(second.mutationId)
            assertNotEquals(first.mutationId, second.mutationId)
            assertEquals(second.mutationId, retry.mutationId)
            assertEquals(listOf(first.mutationId, second.mutationId), retry.sentMutationIds)
        }

    @Test
    fun should_keepOnlyTheNewestEightStamps_when_aRowIsEditedAndSentManyTimes() =
        runTest {
            // Given
            (0..9).forEach {
                outbox.enqueue(mutation(clientUpdatedAt = "2026-08-26T10:0$it:00Z"))
                outbox.takeBatch(10, "push-$it")
            }

            // When
            val stamps = outbox.pendingFor("ROUTINE", "r1")!!.sentStamps!!

            // Then
            assertEquals(8, stamps.size)
            assertEquals("2026-08-26T10:09:00Z", stamps.last())
            assertEquals("2026-08-26T10:02:00Z", stamps.first())
        }

    @Test
    fun should_emitTheCount_when_theQueueChanges() =
        runTest {
            db.outbox().observeCount().test {
                // Given / When / Then
                assertEquals(0, awaitItem())
                outbox.enqueue(mutation())
                assertEquals(1, awaitItem())
                outbox.enqueue(mutation("r2"))
                assertEquals(2, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_returnNothing_when_noMutationIsPending() =
        runTest {
            assertNull(outbox.pendingFor("ROUTINE", "missing"))
            assertNotNull(db)
        }
}
