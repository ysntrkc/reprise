package com.reprise.app.data.sync

import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.toEntity
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.PushConflict
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Port of the `applyConflict` cases in `web/src/db/conflicts.test.ts`. */
@RunWith(RobolectricTestRunner::class)
class ApplyConflictTest {
    private val db: RepriseDatabase = inMemoryDb()

    @After
    fun tearDown() = db.close()

    private fun named(name: String) = buildJsonObject { put("name", name) }

    private fun queued(
        entityType: String = "ROUTINE",
        entityId: String = "r1",
        operation: SyncOperation = SyncOperation.UPSERT,
        baseVersion: Int? = 2,
        clientUpdatedAt: String = "2026-08-26T10:00:00Z",
        payload: JsonElement? = named("mine"),
        sentStamps: List<String>? = null,
        inFlightSince: String? = PUSH,
    ) = OutboxMutation(
        entityType,
        entityId,
        operation,
        baseVersion,
        clientUpdatedAt,
        payload,
        "2026-08-26T10:00:00Z",
        inFlightSince,
        sentStamps,
    )

    private suspend fun put(mutation: OutboxMutation) = db.outbox().put(mutation.toEntity())

    private suspend fun apply(
        reason: String,
        mutation: OutboxMutation,
        serverVersion: Int? = null,
        serverPayload: JsonElement? = null,
        now: String = "2026-08-26T10:05:00Z",
    ) = applyConflict(db, PushConflict(reason, serverVersion, serverPayload), mutation, now, PUSH)

    private suspend fun conflicts() = db.conflicts().observe().first()

    private suspend fun letters() = db.deadLetters().all()

    private suspend fun outbox() = db.outbox().allOrdered()

    @Test
    fun should_queueBothCopiesAndClearTheMutation_when_theVersionMismatched() =
        runTest {
            // Given
            val mutation = queued()
            put(mutation)

            // When
            val outcome = apply("VERSION_MISMATCH", mutation, 5, named("theirs"))

            // Then: the user has to see both, and the mutation stops being retried meanwhile
            assertEquals(ConflictOutcome.ASK_USER, outcome)
            val raised = db.conflicts().get("ROUTINE", "r1")!!
            assertEquals("""{"name":"theirs"}""", raised.serverPayload)
            assertEquals("""{"name":"mine"}""", raised.localPayload)
            assertTrue(outbox().isEmpty())
        }

    @Test
    fun should_deadLetterVisiblyAndStopRetrying_when_theMutationIsPermanentlyRefused() =
        runTest {
            val mutation = queued()
            put(mutation)
            assertEquals(ConflictOutcome.DEAD_LETTER, apply("MALFORMED", mutation))
            assertTrue(outbox().isEmpty())
            assertEquals(1, letters().size)
        }

    @Test
    fun should_leaveTheMutationQueued_when_theFailureIsTransient() =
        runTest {
            val mutation = queued()
            put(mutation)
            assertEquals(ConflictOutcome.RETRY, apply("APPLY_FAILED", mutation))
            assertEquals(1, outbox().size)
            assertNull(outbox().single().inFlightSince)
            assertTrue(letters().isEmpty())
        }

    @Test
    fun should_markTheQueuedRowAndClearItsFlightStamp_when_aReferenceIsUnresolved() =
        runTest {
            // Given
            val sent = queued(entityType = "SYMPTOM_ENTRY", entityId = "e1")
            put(sent)

            // When
            val outcome = apply("UNRESOLVED_REFERENCE", sent, now = "2026-09-23T10:05:00Z")

            // Then
            assertEquals(ConflictOutcome.RETRY, outcome)
            val row = db.outbox().get("SYMPTOM_ENTRY", "e1")!!
            assertEquals("UNRESOLVED_REFERENCE", row.waitingOn)
            assertEquals("2026-09-23T10:05:00Z", row.waitingSince)
            assertNull(row.inFlightSince)
            assertTrue(letters().isEmpty())
            assertTrue(conflicts().isEmpty())
        }

    @Test
    fun should_dropQuietly_when_aDeleteMeetsARowThatIsAlreadyDeleted() =
        runTest {
            val mutation = queued(operation = SyncOperation.DELETE, payload = null)
            put(mutation)
            assertEquals(ConflictOutcome.DROP, apply("DELETED", mutation, 3, named("gone")))
            assertTrue(outbox().isEmpty())
            assertTrue(conflicts().isEmpty())
            assertTrue(letters().isEmpty())
        }

    @Test
    fun should_dropQuietlyWithoutADeadLetter_when_theRowNeverExisted() =
        runTest {
            val mutation = queued(operation = SyncOperation.DELETE)
            put(mutation)
            assertEquals(ConflictOutcome.DROP, apply("NOT_FOUND", mutation))
            assertTrue(outbox().isEmpty())
            assertTrue(letters().isEmpty())
        }

    @Test
    fun should_recordBothCopiesAndTheMomentItWasRaised_when_theUserMustChoose() =
        runTest {
            // Given
            val pending = queued()
            put(pending)

            // When
            apply("VERSION_MISMATCH", pending, 9, named("theirs"), now = "2026-08-26T12:00:00Z")

            // Then
            val record = db.conflicts().get("ROUTINE", "r1")!!
            assertEquals(9, record.serverVersion)
            assertEquals("2026-08-26T12:00:00Z", record.raisedAt)
            assertEquals("VERSION_MISMATCH", record.reason)
            assertEquals("UPSERT", record.operation)
        }

    @Test
    fun should_stampTheDeadLetterWithTheGivenTime_when_theRefusalIsPermanent() =
        runTest {
            val pending = queued()
            put(pending)
            apply("FORBIDDEN", pending, now = "2026-08-26T13:30:00Z")
            val letter = letters().single()
            assertEquals("2026-08-26T13:30:00Z", letter.raisedAt)
            assertEquals("FORBIDDEN", letter.reason)
            assertEquals("ROUTINE", letter.entityType)
        }

    @Test
    fun should_recordNull_when_theServerRefusesWithoutNamingAVersion() =
        runTest {
            // Given: 0 is a real version, so it cannot double as "unknown"
            val pending = queued()
            put(pending)

            // When
            apply("DELETED", pending)

            // Then
            val record = db.conflicts().get("ROUTINE", "r1")!!
            assertNull(record.serverVersion)
            assertNull(record.serverPayload)
        }

    @Test
    fun should_writeToExactlyOneTable_when_eachReasonMeetsEachOperation() =
        runTest {
            listOf(
                Triple("VERSION_MISMATCH", SyncOperation.UPSERT, 1 to 0),
                Triple("DELETED", SyncOperation.UPSERT, 1 to 0),
                Triple("FORBIDDEN", SyncOperation.UPSERT, 0 to 1),
                Triple("MALFORMED", SyncOperation.UPSERT, 0 to 1),
                Triple("NOT_FOUND", SyncOperation.UPSERT, 0 to 1),
                Triple("NOT_FOUND", SyncOperation.DELETE, 0 to 0),
                Triple("APPLY_FAILED", SyncOperation.UPSERT, 0 to 0),
            ).forEachIndexed { index, (reason, operation, expected) ->
                // Given: a fresh entity per case, so the counts are this case's alone
                val id = "case$index"
                val pending = queued(entityId = id, operation = operation)
                put(pending)

                // When
                apply(reason, pending)

                // Then
                assertEquals("$reason/$operation conflicts", expected.first, conflicts().count { it.entityId == id })
                assertEquals("$reason/$operation letters", expected.second, letters().count { it.entityId == id })
            }
        }

    @Test
    fun should_keepTheNewerEditAndAskNothing_when_theQueuedRecordIsNotTheOneThatWasSent() =
        runTest {
            // Given: the merge cleared the in-flight token, which is what says "not yours"
            val sent = queued(payload = named("older"))
            put(sent.copy(payload = named("newer"), inFlightSince = null))

            // When
            val outcome = apply("VERSION_MISMATCH", sent, 5, named("theirs"))

            // Then
            assertEquals(ConflictOutcome.SUPERSEDED, outcome)
            assertTrue(conflicts().isEmpty())
            assertEquals("""{"name":"newer"}""", outbox().single().payload)
        }

    @Test
    fun should_notMarkANewerEdit_when_anOlderRefusalArrives() =
        runTest {
            val sent = queued(entityType = "SYMPTOM_ENTRY", entityId = "e1")
            put(sent.copy(payload = buildJsonObject { put("severity", 2) }, inFlightSince = null))
            assertEquals(ConflictOutcome.SUPERSEDED, apply("UNRESOLVED_REFERENCE", sent))
            assertNull(db.outbox().get("SYMPTOM_ENTRY", "e1")!!.waitingOn)
        }

    @Test
    fun should_keepTheNewerEditAndWriteNoDeadLetter_when_aPermanentRefusalArrivesAfterANewerSave() =
        runTest {
            val sent = queued(payload = named("older"))
            put(sent.copy(payload = named("newer"), inFlightSince = null))
            assertEquals(ConflictOutcome.SUPERSEDED, apply("MALFORMED", sent))
            assertTrue(letters().isEmpty())
            assertEquals("""{"name":"newer"}""", outbox().single().payload)
        }

    @Test
    fun should_askNothing_when_theQueuedRecordIsGoneAltogether() =
        runTest {
            assertEquals(ConflictOutcome.SUPERSEDED, apply("VERSION_MISMATCH", queued(), 5, named("theirs")))
            assertTrue(conflicts().isEmpty())
        }

    @Test
    fun should_sayTheChangeIsOnlyOnThisDevice_when_itIsDeadLettered() =
        runTest {
            // Given
            val pending = queued(payload = named("my edit"))
            put(pending)

            // When
            apply("FORBIDDEN", pending)

            // Then: what happened, where the change now lives, and the copy itself
            assertEquals(
                "The server permanently refused this change. It was not saved to the server and exists only on " +
                    "this device. Your copy: {\"name\":\"my edit\"}",
                letters().single().detail,
            )
        }

    @Test
    fun should_deadLetterTheEditRatherThanDiscardIt_when_anUpsertNamesARowTheServerNeverHad() =
        runTest {
            val pending = queued(payload = named("my edit"))
            put(pending)
            assertEquals(ConflictOutcome.DEAD_LETTER, apply("NOT_FOUND", pending))
            assertEquals("NOT_FOUND", letters().single().reason)
            assertTrue(outbox().isEmpty())
        }

    // --- the server copy is an earlier push from this device

    private fun ours(stamp: String = "2026-08-26T10:00:00Z") =
        buildJsonObject {
            put("name", "mine")
            put("clientUpdatedAt", stamp)
        }

    @Test
    fun should_rebaseOnTheServerVersionAndAskNothing_when_theServerHoldsAStampThisRowAlreadySent() =
        runTest {
            // Given: sent once at 10:00, edited at 10:02 before the retry
            val mutation =
                queued(
                    clientUpdatedAt = "2026-08-26T10:02:00.000Z",
                    payload = named("mine, edited"),
                    sentStamps = listOf("2026-08-26T10:00:00.000Z", "2026-08-26T10:02:00.000Z"),
                )
            put(mutation)

            // When
            val outcome = apply("VERSION_MISMATCH", mutation, 3, ours())

            // Then: the newer edit stays queued against the version the server really holds
            assertEquals(ConflictOutcome.REBASED, outcome)
            assertTrue(conflicts().isEmpty())
            val row = outbox().single()
            assertEquals(3, row.baseVersion)
            assertEquals("""{"name":"mine, edited"}""", row.payload)
            assertNull(row.inFlightSince)
            assertNull(row.sentStamps)
        }

    @Test
    fun should_dropTheQueuedRecordAndAskNothing_when_theServerAlreadyHoldsThisVeryRecord() =
        runTest {
            val mutation = queued(sentStamps = listOf("2026-08-26T10:00:00.000Z"))
            put(mutation)
            assertEquals(ConflictOutcome.ALREADY_APPLIED, apply("VERSION_MISMATCH", mutation, 3, ours()))
            assertTrue(outbox().isEmpty())
            assertTrue(conflicts().isEmpty())
        }

    @Test
    fun should_dropALostReplaceOnlyWithTheMatchingStampVersion_when_thePushResponseArrives() =
        runTest {
            val rig = SyncRig()
            try {
                // Given: the same two-version jump, with and without proof of the stamped write
                for (id in listOf("stamped", "legacy")) {
                    // A persisted retry from the pre-id client, not a new enqueue.
                    val legacy = queued(entityId = id)
                    rig.db.outbox().put(legacy.copy(sentStamps = listOf(legacy.clientUpdatedAt)).toEntity())
                }
                val stamped = conflict("stamped", "VERSION_MISMATCH", serverVersion = 4, serverPayload = ours())
                val legacy = conflict("legacy", "VERSION_MISMATCH", serverVersion = 4, serverPayload = ours())
                rig.pushAnswer(conflicts = listOf(JsonObject(stamped + ("stampVersion" to JsonPrimitive(4))), legacy))

                // When
                rig.engine.push(NOW)

                // Then
                assertTrue(
                    rig.db
                        .outbox()
                        .allOrdered()
                        .isEmpty(),
                )
                assertNull(rig.db.conflicts().get("ROUTINE", "stamped"))
                assertEquals(
                    4,
                    rig.db
                        .conflicts()
                        .get("ROUTINE", "legacy")
                        ?.serverVersion,
                )
            } finally {
                rig.close()
            }
        }

    @Test
    fun should_matchTheMutationIdNotTheStamp_when_twoDevicesWriteInTheSameMillisecond() =
        runTest {
            val rig = SyncRig()
            try {
                // Given: two id-bearing edits, each answered with the same stamp and stamp version
                rig.outbox.enqueue(queued(entityId = "mine", inFlightSince = null))
                rig.outbox.enqueue(queued(entityId = "other", inFlightSince = null))
                val sentId =
                    rig.db
                        .outbox()
                        .allOrdered()
                        .single { it.entityId == "mine" }
                        .mutationId!!

                fun answer(
                    id: String,
                    stampMutationId: String,
                ) = JsonObject(
                    conflict(id, "VERSION_MISMATCH", serverVersion = 4, serverPayload = ours()) +
                        mapOf("stampVersion" to JsonPrimitive(4), "stampMutationId" to JsonPrimitive(stampMutationId)),
                )
                rig.pushAnswer(
                    conflicts = listOf(answer("mine", sentId), answer("other", "01994473-6000-7000-8000-0000000000ff")),
                )

                // When
                rig.engine.push(NOW)

                // Then: only the other device's write asks the user
                assertTrue(
                    rig.db
                        .outbox()
                        .allOrdered()
                        .isEmpty(),
                )
                assertNull(rig.db.conflicts().get("ROUTINE", "mine"))
                assertEquals(
                    4,
                    rig.db
                        .conflicts()
                        .get("ROUTINE", "other")
                        ?.serverVersion,
                )
            } finally {
                rig.close()
            }
        }

    @Test
    fun should_treatACreateAsApplied_when_theServerRowIsStillAtItsFirstVersion() =
        runTest {
            val mutation = queued(baseVersion = null, sentStamps = listOf("2026-08-26T10:00:00.000Z"))
            put(mutation)
            assertEquals(ConflictOutcome.ALREADY_APPLIED, apply("VERSION_MISMATCH", mutation, 0, ours()))
        }

    @Test
    fun should_resendTheDeleteAtTheCreatesVersion_when_itWasQueuedWhileTheCreateWasInFlight() =
        runTest {
            // Given: the delete merged into the create's entry, keeping its null base and its stamp
            val mutation =
                queued(
                    operation = SyncOperation.DELETE,
                    payload = null,
                    baseVersion = null,
                    clientUpdatedAt = "2026-08-26T10:01:00Z",
                    sentStamps = listOf("2026-08-26T10:00:00.000Z", "2026-08-26T10:01:00Z"),
                )
            put(mutation)

            // When
            val outcome = apply("VERSION_MISMATCH", mutation, 0, ours())

            // Then
            assertEquals(ConflictOutcome.REBASED, outcome)
            val row = outbox().single()
            assertEquals("DELETE", row.operation)
            assertEquals(0, row.baseVersion)
            assertNull(row.inFlightSince)
        }

    @Test
    fun should_stillAskTheUser_when_theServerCopyCarriesAStampThisRowNeverSent() =
        runTest {
            val mutation = queued(sentStamps = listOf("2026-08-26T10:00:00.000Z"))
            put(mutation)
            assertEquals(ConflictOutcome.ASK_USER, apply("VERSION_MISMATCH", mutation, 3, ours("2026-08-26T09:00:00Z")))
            assertEquals(1, conflicts().size)
        }

    @Test
    fun should_stillAskTheUser_when_theRowWasDeletedOnTheServerEvenIfTheStampIsOurs() =
        runTest {
            val mutation = queued(sentStamps = listOf("2026-08-26T10:00:00.000Z"))
            put(mutation)
            assertEquals(ConflictOutcome.ASK_USER, apply("DELETED", mutation, 3, ours()))
            assertEquals(1, conflicts().size)
        }

    private companion object {
        /** The token `takeBatch` stamps on every record one push carries. */
        const val PUSH = "push-1"
    }
}
