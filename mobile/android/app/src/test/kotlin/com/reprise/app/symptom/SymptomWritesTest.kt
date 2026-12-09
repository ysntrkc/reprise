package com.reprise.app.symptom

import com.reprise.app.data.db.DeadLetterEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.mutation
import com.reprise.app.data.db.toEntity
import com.reprise.app.data.sync.applyChange
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

private const val ENTRY = "018f0000-0000-7000-8000-000000000001"
private const val ISSUE = "018f0000-0000-7000-8000-000000000002"
private const val SESSION = "018f0000-0000-7000-8000-000000000003"
private const val EXERCISE = "018f0000-0000-7000-8000-000000000004"

@RunWith(RobolectricTestRunner::class)
class SymptomWritesTest {
    private lateinit var db: RepriseDatabase
    private lateinit var outbox: OutboxRepository
    private lateinit var writes: SymptomWrites
    private lateinit var reads: SymptomReads
    private val now = Instant.parse("2026-11-25T10:00:00Z")
    private val ids = ArrayDeque(listOf(ENTRY, ISSUE))
    private var syncs = 0

    @Before
    fun setUp() {
        db = inMemoryDb()
        outbox = OutboxRepository(db)
        writes =
            SymptomWrites(db, outbox, syncNow = { syncs++ }, mintId = { ids.removeFirst() }, todayOf = { "2026-11-25" })
        reads = SymptomReads(MirrorReads(db.mirror()), db)
    }

    @After
    fun tearDown() = db.close()

    private fun entry(
        id: String? = null,
        version: Int? = null,
        issueId: String? = null,
        sessionId: String? = null,
        exerciseId: String? = null,
    ) = SymptomEntryPayload(
        id = id,
        version = version,
        occurredOn = "2026-11-24",
        bodyRegion = "KNEE_LEFT",
        severity = 4,
        description = "twinge",
        issueId = issueId,
        relatedSessionId = sessionId,
        relatedExerciseId = exerciseId,
    )

    private fun issue(
        id: String? = null,
        version: Int? = null,
    ) = SymptomIssuePayload(
        id = id,
        version = version,
        title = "Knee",
        bodyRegion = "KNEE_LEFT",
        openedOn = "2026-11-20",
    )

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private suspend fun row(
        type: String,
        id: String,
    ): JsonObject? = db.mirror().get(type, id)?.let { json(it.data) }

    private suspend fun seedRow(
        type: String,
        id: String,
        data: String,
    ) = db.mirror().upsert(listOf(MirrorEntity(type, id, "2026-11-24T10:00:00Z", null, data)))

    private suspend fun seedEntry(
        data: String =
            """{"occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":4,"version":3,""" +
                """"relatedSessionId":"$SESSION","issueId":"$ISSUE","relatedExerciseId":"$EXERCISE"}""",
    ) = seedRow("SYMPTOM_ENTRY", ENTRY, data)

    @Test
    fun should_landTheRowAndItsOutboxEntryTogether_when_anEntryIsCreated() =
        runTest {
            // When
            val result = writes.saveEntry(entry(), now)

            // Then
            assertEquals(SymptomResult.Saved(ENTRY), result)
            assertEquals("KNEE_LEFT", row("SYMPTOM_ENTRY", ENTRY)!!["bodyRegion"]!!.jsonPrimitive.content)
            val queued = outbox.pendingFor("SYMPTOM_ENTRY", ENTRY)!!
            assertEquals(SyncOperation.UPSERT, queued.operation)
            assertNull(queued.baseVersion)
            assertEquals("2026-11-25T10:00:00.000Z", queued.clientUpdatedAt)
            assertEquals(1, syncs)
        }

    @Test
    fun should_leaveNeitherTheRowNorTheOutboxEntry_when_theEnqueueThrowsInsideTheTransaction() =
        runTest {
            // Given a database write failure after the mirror upsert
            db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER refuse_outbox BEFORE INSERT ON outbox BEGIN SELECT RAISE(ABORT, 'outbox unavailable'); END",
            )

            // When
            val failure = runCatching { writes.saveEntry(entry(), now) }.exceptionOrNull()

            // Then
            assertNotNull(failure)
            assertNull(db.mirror().get("SYMPTOM_ENTRY", ENTRY))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals(0, syncs)
        }

    @Test
    fun should_leaveNothing_when_theSecondRowOfAnEntryWithANewIssueFails() =
        runTest {
            // Given the outbox refuses the entry (second insert) but not the issue
            db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER refuse_entry BEFORE INSERT ON outbox WHEN NEW.entity_type = 'SYMPTOM_ENTRY' " +
                    "BEGIN SELECT RAISE(ABORT, 'no'); END",
            )

            // When
            val failure = runCatching { writes.saveEntryWithNewIssue(entry(), issue(), now) }.exceptionOrNull()

            // Then
            assertNotNull(failure)
            assertNull(db.mirror().get("SYMPTOM_ISSUE", ISSUE))
            assertNull(outbox.pendingFor("SYMPTOM_ISSUE", ISSUE))
        }

    @Test
    fun should_takeTheIssueBeforeTheEntry_when_anEntryIsCreatedWithANewIssue() =
        runTest {
            // Given the issue is minted first
            ids.clear()
            ids.addAll(listOf(ISSUE, ENTRY))

            // When
            val result = writes.saveEntryWithNewIssue(entry(), issue(), now)

            // Then
            assertEquals(SymptomResult.Saved(ENTRY, ISSUE), result)
            assertEquals(ISSUE, row("SYMPTOM_ENTRY", ENTRY)!!["issueId"]!!.jsonPrimitive.content)
            val batch = outbox.takeBatch(10, "2026-11-25T10:00:05Z")
            assertEquals(listOf("SYMPTOM_ISSUE", "SYMPTOM_ENTRY"), batch.map { it.entityType })
            assertEquals("2026-11-25T10:00:00.001Z", batch.last().queuedAt)
        }

    @Test
    fun should_takeTheSessionBeforeTheEntry_when_theSessionIsStillUnsent() =
        runTest {
            // Given an unsent session
            outbox.enqueue(
                mutation(SESSION, entityType = "WORKOUT_SESSION", queuedAt = "2026-11-25T10:00:00.000Z"),
            )

            // When
            writes.saveEntry(entry(sessionId = SESSION), now)

            // Then
            val batch = outbox.takeBatch(10, "2026-11-25T10:00:05Z")
            assertEquals(listOf("WORKOUT_SESSION", "SYMPTOM_ENTRY"), batch.map { it.entityType })
        }

    @Test
    fun should_queueATombstoneAndDropTheRowFromTheDiary_when_anEntryIsDeleted() =
        runTest {
            // Given
            seedEntry()
            assertEquals(1, reads.entries().first().size)

            // When
            writes.deleteEntry(ENTRY, now)

            // Then
            val queued = outbox.pendingFor("SYMPTOM_ENTRY", ENTRY)!!
            assertEquals(SyncOperation.DELETE, queued.operation)
            assertEquals(3, queued.baseVersion)
            assertTrue(reads.entries().first().isEmpty())
        }

    @Test
    fun should_writeNothingAndReturnTheMessage_when_theInputIsInvalid() =
        runTest {
            // When
            val result = writes.saveEntry(entry().copy(occurredOn = "2026-12-01"), now)

            // Then
            assertEquals(SymptomResult.Invalid(mapOf("occurredOn" to "Date must not be in the future")), result)
            assertNull(db.mirror().get("SYMPTOM_ENTRY", ENTRY))
            assertNull(outbox.pendingFor("SYMPTOM_ENTRY", ENTRY))
            assertEquals(0, syncs)
        }

    @Test
    fun should_writeNothing_when_theNewIssueIsInvalid() =
        runTest {
            // When
            val result = writes.saveEntryWithNewIssue(entry(), issue().copy(title = " "), now)

            // Then
            assertEquals(SymptomResult.Invalid(mapOf("issue.title" to "A title is required")), result)
            assertNull(db.mirror().get("SYMPTOM_ENTRY", ENTRY))
            assertNull(db.mirror().get("SYMPTOM_ISSUE", ISSUE))
        }

    @Test
    fun should_clearOnlyTheMappedField_when_aLinkIsRemoved() =
        runTest {
            for (
            (link, field) in
            listOf(
                SymptomLink.SESSION to "relatedSessionId",
                SymptomLink.EXERCISE to "relatedExerciseId",
                SymptomLink.ISSUE to "issueId",
            )
            ) {
                // Given
                seedEntry()

                // When
                writes.removeLink(ENTRY, link, now)

                // Then
                val payload = outbox.pendingFor("SYMPTOM_ENTRY", ENTRY)!!.payload!!.jsonObject
                val cleared =
                    listOf("relatedSessionId", "relatedExerciseId", "issueId").filter {
                        payload[it] ==
                            JsonNull
                    }
                assertEquals(listOf(field), cleared)
                assertEquals(3, outbox.pendingFor("SYMPTOM_ENTRY", ENTRY)!!.baseVersion)
                db.outbox().delete("SYMPTOM_ENTRY", ENTRY)
            }
        }

    @Test
    fun should_replaceOnlyTheMappedField_when_anotherLinkIsChosen() =
        runTest {
            // Given
            seedEntry()
            val other = "018f0000-0000-7000-8000-0000000000aa"

            // When
            writes.chooseLink(ENTRY, SymptomLink.SESSION, other, now)

            // Then
            val payload = outbox.pendingFor("SYMPTOM_ENTRY", ENTRY)!!.payload!!.jsonObject
            assertEquals(other, payload["relatedSessionId"]!!.jsonPrimitive.content)
            assertEquals(ISSUE, payload["issueId"]!!.jsonPrimitive.content)
            assertEquals(EXERCISE, payload["relatedExerciseId"]!!.jsonPrimitive.content)
        }

    @Test
    fun should_closeAndReopenAnIssue_when_itsResolvedOnIsSetAndCleared() =
        runTest {
            // Given
            seedRow(
                "SYMPTOM_ISSUE",
                ISSUE,
                """{"title":"Knee","bodyRegion":"KNEE_LEFT","openedOn":"2026-11-20","version":2}""",
            )

            // When / Then
            writes.closeIssue(ISSUE, now)
            assertEquals("2026-11-25", row("SYMPTOM_ISSUE", ISSUE)!!["resolvedOn"]!!.jsonPrimitive.content)
            assertEquals(2, outbox.pendingFor("SYMPTOM_ISSUE", ISSUE)!!.baseVersion)
            assertEquals(
                1,
                reads
                    .issues()
                    .first()
                    .resolved.size,
            )

            writes.reopenIssue(ISSUE, now)
            assertEquals(JsonNull, row("SYMPTOM_ISSUE", ISSUE)!!["resolvedOn"] ?: JsonNull)
            assertEquals(
                1,
                reads
                    .issues()
                    .first()
                    .open.size,
            )
        }

    @Test
    fun should_queueATombstone_when_anIssueIsDeleted() =
        runTest {
            // Given
            seedRow("SYMPTOM_ISSUE", ISSUE, """{"title":"Knee","openedOn":"2026-11-20","version":2}""")

            // When
            writes.deleteIssue(ISSUE, now)

            // Then
            assertEquals(SyncOperation.DELETE, outbox.pendingFor("SYMPTOM_ISSUE", ISSUE)!!.operation)
            assertNull(db.mirror().get("SYMPTOM_ISSUE", ISSUE))
        }

    @Test
    fun should_updateTheDiaryFlowWithoutResubscribing_when_aPulledChangeIsApplied() =
        runTest {
            // Given a collector already running over the diary
            val seen = mutableListOf<Int>()
            val job =
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                    reads.entries().collect { seen += it.size }
                }
            kotlinx.coroutines.delay(300)

            // When a pulled change lands
            applyChange(
                db,
                json(
                    """{"entityType":"SYMPTOM_ENTRY","id":"$ENTRY","version":1,"updatedAt":"2026-11-25T09:00:00Z","occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":3}""",
                ),
            )

            // Then
            val deadline = System.currentTimeMillis() + 5000
            while (seen.lastOrNull() != 1 && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(20)
            job.cancel()
            assertEquals(1, seen.last())
        }

    @Test
    fun should_reportWaitingAndBrokenLinks_when_anEntryWaitsOnAnUnresolvedReference() =
        runTest {
            // Given an entry waiting, whose session has a dead letter and whose issue is missing
            seedEntry(
                """{"occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":4,"version":1,"relatedSessionId":"$SESSION","issueId":"$ISSUE"}""",
            )
            seedRow("WORKOUT_SESSION", SESSION, """{"version":1}""")
            db.deadLetters().insert(
                DeadLetterEntity(
                    entityType = "WORKOUT_SESSION",
                    entityId = SESSION,
                    reason = "MALFORMED",
                    detail = "x",
                    raisedAt = "2026-11-25T09:00:00Z",
                ),
            )
            assertEquals(BrokenLinks(BrokenStatus.OK, emptyList()), reads.brokenLinks(ENTRY).first())

            // When the entry is parked
            db.outbox().put(
                mutation(ENTRY, entityType = "SYMPTOM_ENTRY", waitingOn = "UNRESOLVED_REFERENCE").toEntity(),
            )

            // Then
            assertEquals(setOf(ENTRY), reads.waitingIds().first())
            assertEquals(
                BrokenLinks(BrokenStatus.BROKEN, listOf(SymptomLink.SESSION, SymptomLink.ISSUE)),
                reads.brokenLinks(ENTRY).first(),
            )
        }

    @Test
    fun should_beNotAcceptedYet_when_waitingWithEveryLinkHealthy() =
        runTest {
            // Given
            seedEntry(
                """{"occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":4,"version":1,"issueId":"$ISSUE"}""",
            )
            seedRow("SYMPTOM_ISSUE", ISSUE, """{"title":"Knee","version":1}""")
            db.outbox().put(
                mutation(ENTRY, entityType = "SYMPTOM_ENTRY", waitingOn = "UNRESOLVED_REFERENCE").toEntity(),
            )

            // Then
            assertEquals(BrokenLinks(BrokenStatus.NOT_ACCEPTED_YET, emptyList()), reads.brokenLinks(ENTRY).first())
        }
}
