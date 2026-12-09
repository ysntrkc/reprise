package com.reprise.app.conflict

import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.toEntity
import com.reprise.app.data.db.toMutation
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val NOW = "2026-08-27T10:00:00Z"
private const val ID = "018f0000-0000-7000-8000-0000000000a1"
private const val QUEUED = "2026-08-27T09:30:00Z"
private const val EDITED = "2026-08-27T09:45:00Z"
private const val BASE =
    """"performedOn":"2026-08-20","placeId":null,"startedAt":null,"durationSeconds":null,""" +
        """"perceivedEffort":null,"routineId":null,"exercises":[]"""

private const val SERVER_COMPLETED =
    """{$BASE,"status":"COMPLETED","completedAt":"2026-08-20T09:00:00Z","note":null,"version":4}"""

private const val LOCAL_REOPENED =
    """{$BASE,"status":"DRAFT","completedAt":null,"note":"extra set","reopenedAt":"$NOW"}"""

private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

private fun obj(text: String): JsonObject = json(text).jsonObject

/** Port of `web/src/features/sync/resolve.test.ts` and the `resolveConflict` cases of `ConflictBanner.test.tsx`. */
@RunWith(RobolectricTestRunner::class)
class ResolveConflictTest {
    private val db: RepriseDatabase = inMemoryDb()

    @After
    fun tearDown() = db.close()

    private fun conflict(
        type: String = "WORKOUT_SESSION",
        id: String = ID,
        reason: String = "REOPEN_WINDOW_CLOSED",
        operation: String = "UPSERT",
        serverVersion: Int? = 4,
        serverPayload: String? = SERVER_COMPLETED,
        localPayload: String? = LOCAL_REOPENED,
        raisedAt: String = NOW,
    ) = runBlocking {
        db.conflicts().put(
            ConflictEntity(type, id, reason, operation, serverVersion, serverPayload, localPayload, raisedAt),
        )
    }

    private fun queue(
        type: String = "WORKOUT_SESSION",
        operation: SyncOperation = SyncOperation.UPSERT,
        payload: String? = null,
        baseVersion: Int? = 2,
        clientUpdatedAt: String = NOW,
        queuedAt: String = QUEUED,
        inFlightSince: String? = null,
        sentStamps: List<String>? = listOf(NOW),
    ): OutboxMutation {
        val mutation =
            OutboxMutation(
                entityType = type,
                entityId = ID,
                operation = operation,
                baseVersion = baseVersion,
                clientUpdatedAt = clientUpdatedAt,
                payload = payload?.let(::json),
                queuedAt = queuedAt,
                inFlightSince = inFlightSince,
                sentStamps = sentStamps,
            )
        runBlocking { db.outbox().put(mutation.toEntity()) }
        return mutation
    }

    private fun mirror(
        type: String,
        id: String,
        data: String,
    ) = runBlocking { db.mirror().upsert(listOf(MirrorEntity(type, id, EDITED, null, data))) }

    private fun resolve(
        keepMine: Boolean,
        type: String = "WORKOUT_SESSION",
        id: String = ID,
        raisedAt: String = NOW,
        pendingClientUpdatedAt: String? = pendingStamp(type, id),
    ) = runBlocking { resolveConflict(db, type, id, keepMine, NOW, Shown(raisedAt, pendingClientUpdatedAt)) }

    private fun pendingStamp(
        type: String,
        id: String,
    ) = runBlocking { db.outbox().get(type, id)?.clientUpdatedAt }

    private fun queued(
        type: String = "WORKOUT_SESSION",
        id: String = ID,
    ) = runBlocking { db.outbox().get(type, id)?.toMutation() }

    private fun allQueued() = runBlocking { db.outbox().allOrdered().map { it.toMutation() } }

    private fun mirrored(
        type: String = "WORKOUT_SESSION",
        id: String = ID,
    ) = runBlocking {
        db
            .mirror()
            .get(type, id)
            ?.data
            ?.let(::obj)
    }

    private fun conflictCount() = runBlocking { db.conflicts().count() }

    private fun deadLetters() = runBlocking { db.deadLetters().all() }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.int(key: String) = get(key)?.jsonPrimitive?.content?.toInt()

    // --- REOPEN_WINDOW_CLOSED ---

    @Test
    fun should_queueMyChangesLeftCompleted_when_theUserKeepsTheirs() {
        // Given
        conflict()

        // When
        resolve(keepMine = true)

        // Then: queued against the server's version as a completed edit, and the mirror agrees
        val mutation = queued()!!
        assertEquals(4, mutation.baseVersion)
        val payload = mutation.payload!!.jsonObject
        assertEquals("COMPLETED", payload.text("status"))
        assertEquals("2026-08-20T09:00:00Z", payload.text("completedAt"))
        assertEquals(JsonNull, payload["reopenedAt"])
        assertEquals("extra set", payload.text("note"))
        val row = mirrored()!!
        assertEquals(4, row.int("version"))
        assertEquals("COMPLETED", row.text("status"))
        assertEquals("extra set", row.text("note"))
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_keepANewerQueuedEditAndRebaseIt_when_theUserEditedAfterTheRefusal() {
        // Given: after the refusal the user kept logging, queued at the stale base version 2
        conflict()
        queue(payload = """{$BASE,"status":"DRAFT","completedAt":null,"note":"two extra sets","reopenedAt":"$NOW"}""")

        // When
        resolve(keepMine = true)

        // Then: the newer edit survives, rebased, keeping its queue position and none of the old stamps
        val mutation = queued()!!
        assertEquals(4, mutation.baseVersion)
        assertEquals(QUEUED, mutation.queuedAt)
        assertNull(mutation.sentStamps)
        assertEquals("COMPLETED", mutation.payload!!.jsonObject.text("status"))
        assertEquals("two extra sets", mutation.payload!!.jsonObject.text("note"))
    }

    @Test
    fun should_takeTheServerCopy_when_theUserChoosesIt() {
        // Given
        conflict()

        // When
        resolve(keepMine = false)

        // Then
        assertTrue(allQueued().isEmpty())
        assertEquals("COMPLETED", mirrored()!!.text("status"))
    }

    @Test
    fun should_keepANewerDeleteRebased_when_theUserDeletedAfterTheRefusal() {
        for (keepMine in listOf(true, false)) {
            // Given: after the refusal the user deleted the session
            conflict()
            queue(operation = SyncOperation.DELETE)

            // When
            resolve(keepMine = keepMine)

            // Then: a DELETE at the server's version, no mirror row, the conflict gone
            val mutation = queued()!!
            assertEquals(SyncOperation.DELETE, mutation.operation)
            assertEquals(4, mutation.baseVersion)
            assertEquals(QUEUED, mutation.queuedAt)
            assertNull(mutation.sentStamps)
            assertNull(mutation.inFlightSince)
            assertNull(mirrored())
            assertEquals(0, conflictCount())
            runBlocking { db.outbox().delete("WORKOUT_SESSION", ID) }
        }
    }

    @Test
    fun should_discardAQueuedReopenEdit_when_theUserTakesTheServerCopy() {
        // Given
        conflict()
        queue(payload = """{$BASE,"status":"DRAFT","completedAt":null,"note":"more edits","reopenedAt":"$NOW"}""")

        // When
        resolve(keepMine = false)

        // Then
        assertTrue(allQueued().isEmpty())
        assertEquals(4, mirrored()!!.int("version"))
        assertEquals("COMPLETED", mirrored()!!.text("status"))
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_clearTheFlightTokenAndSettleTheConflict_when_resolvingOverAnInFlightEdit() {
        // Given
        conflict()
        queue(
            payload = """{$BASE,"status":"DRAFT","completedAt":null,"note":"in flight edit","reopenedAt":"$NOW"}""",
            inFlightSince = "2026-08-27T09:59:00Z",
            sentStamps = null,
        )

        // When
        resolve(keepMine = true)

        // Then
        assertNull(queued()!!.inFlightSince)
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_writeNothing_when_theServerCopyCarriesNoCompletionTime() {
        // Given
        conflict(serverPayload = """{$BASE,"status":"COMPLETED","completedAt":null,"note":null,"version":4}""")
        val before = queue(payload = LOCAL_REOPENED)
        mirror("WORKOUT_SESSION", ID, """{$BASE,"status":"DRAFT","note":"extra set","version":2}""")
        val mirrorBefore = mirrored()

        // When
        val thrown = runCatching { resolve(keepMine = true) }.exceptionOrNull()

        // Then: rolled back whole
        assertEquals("The server copy carries no completion time", thrown?.message)
        assertEquals(before, queued())
        assertEquals(mirrorBefore, mirrored())
        assertEquals(1, conflictCount())
    }

    @Test
    fun should_writeNothing_when_theLocalCopyIsNotASession() {
        // Given: a local payload that reads as no session at all (no performedOn, no status)
        conflict(localPayload = """{"note":"extra set"}""")

        // When
        val thrown = runCatching { resolve(keepMine = true) }.exceptionOrNull()

        // Then: the web's parse throws here, and nothing is queued
        assertTrue(thrown is IllegalStateException)
        assertNull(queued())
        assertEquals(1, conflictCount())
    }

    @Test
    fun should_writeNothing_when_theCompletedCopyWouldBeRefusedByThePush() {
        // Given: a set carrying both effort scales, which the push refuses MALFORMED
        val set =
            """{"id":"018f0000-0000-7000-8000-0000000005e7","setIndex":0,"setType":"WORKING","perSide":false,""" +
                """"completed":true,"rir":2,"rpe":8}"""
        val exercise =
            """{"id":"018f0000-0000-7000-8000-00000000e8e5","customName":"Pull-up","orderIndex":0,""" +
                """"kind":"STRENGTH","bodyweight":false,"sets":[$set]}"""
        conflict(localPayload = """{"performedOn":"2026-08-20","status":"DRAFT","exercises":[$exercise]}""")

        // When
        val thrown = runCatching { resolve(keepMine = true) }.exceptionOrNull()

        // Then: validated before the queue, as every session write is
        assertTrue(thrown is IllegalStateException)
        assertNull(queued())
        assertEquals(1, conflictCount())
    }

    // --- newest local intent ---

    private val shapes =
        listOf(
            "ROUTINE" to """{"name":"new routine","exercises":[{"id":"child","exerciseId":"e1"}]}""",
            "WORKOUT_SESSION" to
                """{$BASE,"status":"DRAFT","note":"new session",""" +
                """"exercises":[{"id":"child","sets":[{"id":"set","reps":8}]}]}""",
            "PLACE" to """{"name":"new gym","equipment":[{"kind":"BARBELL","barWeight":20}]}""",
            "SYMPTOM_ENTRY" to """{"severity":8,"note":"new symptom","issueId":"issue"}""",
            "SYMPTOM_ISSUE" to """{"name":"new issue","resolvedOn":null}""",
        )

    private fun seedLatest(
        type: String,
        payload: String,
        operation: SyncOperation = SyncOperation.UPSERT,
        reason: String = "VERSION_MISMATCH",
    ): OutboxMutation {
        runBlocking {
            db.conflicts().clear()
            db.outbox().delete(type, ID)
        }
        conflict(
            type = type,
            reason = reason,
            serverPayload = """{"name":"server copy"}""",
            localPayload = """{"name":"refused old copy"}""",
            raisedAt = QUEUED,
        )
        val pending =
            queue(
                type = type,
                operation = operation,
                payload = payload.takeIf { operation == SyncOperation.UPSERT },
                clientUpdatedAt = EDITED,
                sentStamps = null,
            )
        if (operation == SyncOperation.UPSERT) mirror(type, ID, payload)
        return pending
    }

    @Test
    fun should_keepNewestPayloadAndFifoPosition_when_aNewerEditIsQueued() {
        for ((type, payload) in shapes) {
            // Given
            seedLatest(type, payload)

            // When
            resolve(keepMine = true, type = type, raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

            // Then
            val mutation = queued(type)!!
            assertEquals(type, SyncOperation.UPSERT, mutation.operation)
            assertEquals(type, json(payload), mutation.payload)
            assertEquals(type, 4, mutation.baseVersion)
            assertEquals(type, QUEUED, mutation.queuedAt)
            assertEquals(type, obj(payload), mirrored(type))
            assertEquals(type, 0, conflictCount())
        }
    }

    @Test
    fun should_showTheKeptCopy_when_aPullReplacedTheMirrorBeforeTheChoice() {
        // Given: the refusal took the edit out of the queue, so the next pull put the server copy in the mirror
        val theirs = """{"name":"Theirs","archived":false,"mode":"INFERRED","equipment":[]}"""
        conflict(
            type = "PLACE",
            reason = "VERSION_MISMATCH",
            serverVersion = 5,
            serverPayload = theirs,
            localPayload = """{"name":"Mine","archived":false,"mode":"INFERRED","equipment":[]}""",
        )
        mirror("PLACE", ID, theirs.dropLast(1) + ""","version":5}""")

        // When
        resolve(keepMine = true, type = "PLACE")

        // Then: the phone shows what it will send, at the version it is sent against
        assertEquals("Mine", mirrored("PLACE")!!.text("name"))
        assertEquals(5, mirrored("PLACE")!!.int("version"))
        assertEquals(5, queued("PLACE")!!.baseVersion)
    }

    @Test
    fun should_hideTheRow_when_keepingADeleteThatAPullBroughtBack() {
        // Given: a refused delete, and the pull restored the server copy
        val theirs = """{"name":"Theirs","archived":false,"mode":"INFERRED","equipment":[],"version":5}"""
        conflict(
            type = "PLACE",
            reason = "VERSION_MISMATCH",
            operation = "DELETE",
            serverVersion = 5,
            serverPayload = theirs,
            localPayload = null,
        )
        mirror("PLACE", ID, theirs)

        // When
        resolve(keepMine = true, type = "PLACE")

        // Then: the delete is what the phone shows and sends
        assertNull(mirrored("PLACE"))
        assertEquals(SyncOperation.DELETE, queued("PLACE")!!.operation)
    }

    @Test
    fun should_acceptServerCopyAndRemoveNewerQueuedEdit_when_aNewerEditIsQueued() {
        for ((type, payload) in shapes) {
            // Given
            seedLatest(type, payload)

            // When
            resolve(keepMine = false, type = type, raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

            // Then: the mirror's version lives in its document, as a pulled row's does
            assertEquals(type, obj("""{"name":"server copy","version":4}"""), mirrored(type))
            assertTrue(type, allQueued().isEmpty())
            assertEquals(type, 0, conflictCount())
        }
    }

    @Test
    fun should_keepNewerDeleteWithoutResurrectingRefusedUpsert_when_deleteIsQueued() {
        // Given
        seedLatest("ROUTINE", "{}", SyncOperation.DELETE)

        // When
        resolve(keepMine = true, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        val mutation = queued("ROUTINE")!!
        assertEquals(SyncOperation.DELETE, mutation.operation)
        assertEquals(4, mutation.baseVersion)
        assertEquals(QUEUED, mutation.queuedAt)
        assertNull(mirrored("ROUTINE"))
    }

    @Test
    fun should_ignoreStaleChoice_when_newerEditArrivedAfterRender() {
        for (keepMine in listOf(true, false)) {
            // Given
            val pending = seedLatest("ROUTINE", """{"name":"latest"}""")
            val before = mirrored("ROUTINE")

            // When: the sheet showed the queue as it was at QUEUED
            resolve(keepMine = keepMine, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = QUEUED)

            // Then
            assertEquals(pending, queued("ROUTINE"))
            assertEquals(before, mirrored("ROUTINE"))
            assertEquals(1, conflictCount())
        }
    }

    @Test
    fun should_ignoreChoice_when_theShownQueueIdentityNoLongerExists() {
        // Given: an edit arrived after the render that showed none
        seedLatest("ROUTINE", """{"name":"arrived after render"}""")

        // When
        resolve(keepMine = true, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = null)

        // Then
        assertEquals(1, conflictCount())

        // Given: the sheet showed an edit that is gone
        conflict(raisedAt = QUEUED)

        // When
        resolve(keepMine = true, raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        assertEquals(2, conflictCount())
    }

    @Test
    fun should_ignoreChoice_when_conflictWasReplacedByANewerRefusalBeforeTheClick() {
        for (keepMine in listOf(true, false)) {
            // Given
            runBlocking { db.conflicts().clear() }
            conflict(
                type = "ROUTINE",
                reason = "VERSION_MISMATCH",
                serverVersion = 5,
                serverPayload = """{"name":"server copy"}""",
                localPayload = """{"name":"my name"}""",
                raisedAt = "2026-08-27T09:50:00Z",
            )

            // When: the choice carries the raisedAt from before the replacement
            resolve(keepMine = keepMine, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = null)

            // Then
            assertEquals("2026-08-27T09:50:00Z", runBlocking { db.conflicts().get("ROUTINE", ID) }!!.raisedAt)
            assertTrue(allQueued().isEmpty())
        }
    }

    @Test
    fun should_keepMineAtServerVersionWithTokenCleared_when_resolvingOverAnInFlightNewerMutation() {
        // Given
        val pending = seedLatest("WORKOUT_SESSION", """{$BASE,"status":"DRAFT","note":"newer in flight"}""")
        runBlocking { db.outbox().put(pending.copy(inFlightSince = NOW).toEntity()) }

        // When
        resolve(keepMine = true, raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        val mutation = queued()!!
        assertEquals(4, mutation.baseVersion)
        assertNull(mutation.inFlightSince)
        assertEquals("newer in flight", mutation.payload!!.jsonObject.text("note"))
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_removeMutation_when_keepingTheirsOverAnInFlightMutation() {
        // Given
        val pending = seedLatest("WORKOUT_SESSION", """{$BASE,"status":"DRAFT"}""")
        runBlocking { db.outbox().put(pending.copy(inFlightSince = NOW).toEntity()) }

        // When
        resolve(keepMine = false, raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        assertTrue(allQueued().isEmpty())
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_reidentifyNewestTombstonedCopyAndChildren_when_recreatingTombstone() {
        // Given
        seedLatest(
            "ROUTINE",
            """{"id":"$ID","name":"latest","exercises":[{"id":"child","exerciseId":"e1"}]}""",
            reason = "DELETED",
        )

        // When
        resolve(keepMine = true, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then: a new row under fresh ids, children included; references kept
        val all = allQueued()
        assertEquals(1, all.size)
        val mutation = all.single()
        assertNotEquals(ID, mutation.entityId)
        assertNull(mutation.baseVersion)
        assertEquals(QUEUED, mutation.queuedAt)
        val payload = mutation.payload!!.jsonObject
        assertEquals("latest", payload.text("name"))
        val child = payload["exercises"]!!.jsonArray.single().jsonObject
        assertEquals("e1", child.text("exerciseId"))
        assertNotEquals("child", child.text("id"))
        assertNotEquals(ID, payload.text("id"))
        // The new row's own id, in its key and in its document alike
        assertEquals(mutation.entityId, payload.text("id"))
        assertEquals(payload, mirrored("ROUTINE", mutation.entityId))
        assertNull(mirrored("ROUTINE"))
    }

    @Test
    fun should_settleNewerTombstoneDeleteWithoutRecreating_when_eitherIsChosen() {
        for (keepMine in listOf(true, false)) {
            // Given
            seedLatest("ROUTINE", "{}", SyncOperation.DELETE, "DELETED")

            // When
            resolve(keepMine = keepMine, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

            // Then
            assertTrue(allQueued().isEmpty())
            assertNull(mirrored("ROUTINE"))
            assertEquals(0, conflictCount())
        }
    }

    @Test
    fun should_acceptTombstoneAndDiscardNewestQueuedUpsert_when_serverCopyAccepted() {
        // Given
        seedLatest("ROUTINE", """{"name":"latest"}""", reason = "DELETED")

        // When
        resolve(keepMine = false, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        assertTrue(allQueued().isEmpty())
        assertNull(mirrored("ROUTINE"))
    }

    @Test
    fun should_deadLetterNewestQueuedPayloadAndDeleteMutation_when_serverVersionIsNullAndNewerEditQueued() {
        // Given
        conflict(
            type = "ROUTINE",
            reason = "VERSION_MISMATCH",
            serverVersion = null,
            serverPayload = null,
            localPayload = """{"name":"old refused copy"}""",
            raisedAt = QUEUED,
        )
        queue(type = "ROUTINE", payload = """{"name":"newest local edit"}""", clientUpdatedAt = EDITED)

        // When
        resolve(keepMine = true, type = "ROUTINE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        assertEquals(0, conflictCount())
        assertTrue(allQueued().isEmpty())
        val letter = deadLetters().single()
        assertTrue(letter.detail.contains("newest local edit"))
        assertTrue(!letter.detail.contains("old refused copy"))
    }

    // --- PLACE native removal commands (D7) ---

    private val withRemoval =
        """{"name":"Gym","archived":false,"mode":"INFERRED","equipment":[],""" +
            """"nativeEquipmentVersion":1,"removeNativeEquipment":[{"kind":"BARBELL","unit":"lb"}]}"""
    private val serverPlace =
        """{"name":"Gym","archived":false,"mode":"DESCRIBED","equipment":""" +
            """[{"kind":"BARBELL","unit":"lb","mode":"PLENTIFUL","base":45,"step":5,"plates":[]}]}"""
    private val placeMirror = """{"name":"Gym","archived":false,"mode":"INFERRED","equipment":[]}"""

    private fun seedPlace(
        pending: String,
        mirrorData: String = placeMirror,
    ) {
        conflict(
            type = "PLACE",
            reason = "VERSION_MISMATCH",
            serverPayload = serverPlace,
            localPayload = withRemoval,
            raisedAt = QUEUED,
        )
        queue(type = "PLACE", payload = pending, clientUpdatedAt = EDITED, sentStamps = null)
        mirror("PLACE", ID, mirrorData)
    }

    @Test
    fun should_keepMarkerAndNamedRemovalsAndRebaseOnlyBaseVersion_when_keepingMineWithRemovals() {
        // Given
        seedPlace(withRemoval)

        // When
        resolve(keepMine = true, type = "PLACE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then: the commands ride the queued payload; the mirror never holds them
        val mutation = queued("PLACE")!!
        assertEquals(4, mutation.baseVersion)
        assertEquals(QUEUED, mutation.queuedAt)
        assertEquals(json(withRemoval), mutation.payload)
        assertEquals(obj(placeMirror), mirrored("PLACE"))
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_requeueCommandsFromTheRefusedPayload_when_nothingNewerIsPending() {
        // Given: the refused push is the only copy of the user's intent
        seedPlace(withRemoval)
        runBlocking { db.outbox().delete("PLACE", ID) }

        // When
        resolve(keepMine = true, type = "PLACE", raisedAt = QUEUED, pendingClientUpdatedAt = null)

        // Then
        val mutation = queued("PLACE")!!
        assertEquals(4, mutation.baseVersion)
        assertEquals(json(withRemoval), mutation.payload)
    }

    @Test
    fun should_queueNoRemovalCommands_when_keepingMineWithoutRemovals() {
        // Given: a rename
        val rename =
            """{"name":"Renamed","archived":false,"mode":"INFERRED","equipment":[],"nativeEquipmentVersion":1}"""
        seedPlace(rename, """{"name":"Renamed","archived":false,"mode":"INFERRED","equipment":[]}""")

        // When
        resolve(keepMine = true, type = "PLACE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        val payload = queued("PLACE")!!.payload!!.jsonObject
        assertEquals(obj(rename), payload)
        assertTrue("removeNativeEquipment" !in payload)
    }

    @Test
    fun should_clearQueuedCommandsAndWriteServerCopy_when_keepingTheirs() {
        // Given
        seedPlace(withRemoval)

        // When
        resolve(keepMine = false, type = "PLACE", raisedAt = QUEUED, pendingClientUpdatedAt = EDITED)

        // Then
        assertTrue(allQueued().isEmpty())
        assertEquals(JsonObject(obj(serverPlace) + ("version" to JsonPrimitive(4))), mirrored("PLACE"))
    }

    @Test
    fun should_ignoreStaleChoiceAndKeepCommands_when_aNewerPendingEditReplacedTheShownOne() {
        // Given
        seedPlace(withRemoval)

        // When: the sheet showed an older pending edit
        resolve(keepMine = false, type = "PLACE", raisedAt = QUEUED, pendingClientUpdatedAt = QUEUED)

        // Then
        assertEquals(json(withRemoval), queued("PLACE")!!.payload)
        assertEquals(1, conflictCount())
    }

    // --- from ConflictBanner.test.tsx's resolveConflict cases ---

    private fun routineConflict(
        reason: String = "VERSION_MISMATCH",
        operation: String = "UPSERT",
        serverVersion: Int? = 5,
        serverPayload: String? = """{"name":"their name"}""",
        localPayload: String? = """{"name":"my name"}""",
    ) = conflict(
        type = "ROUTINE",
        id = "r1",
        reason = reason,
        operation = operation,
        serverVersion = serverVersion,
        serverPayload = serverPayload,
        localPayload = localPayload,
        raisedAt = "2026-08-26T10:00:00Z",
    )

    private fun resolveRoutine(keepMine: Boolean) =
        resolve(keepMine, type = "ROUTINE", id = "r1", raisedAt = "2026-08-26T10:00:00Z", pendingClientUpdatedAt = null)

    @Test
    fun should_requeueAtTheServerVersion_when_theUserKeepsTheirOwnCopy() {
        // Given
        routineConflict()

        // When
        resolveRoutine(keepMine = true)

        // Then: re-sending at the old baseVersion would just conflict again forever
        val mutation = queued("ROUTINE", "r1")!!
        assertEquals(5, mutation.baseVersion)
        assertEquals(json("""{"name":"my name"}"""), mutation.payload)
        assertEquals(NOW, mutation.queuedAt)
    }

    @Test
    fun should_replaceTheMirrorAndQueueNothing_when_theUserKeepsTheServerCopy() {
        // Given
        routineConflict()

        // When
        resolveRoutine(keepMine = false)

        // Then
        assertEquals("their name", mirrored("ROUTINE", "r1")!!.text("name"))
        assertTrue(allQueued().isEmpty())
    }

    @Test
    fun should_requeueADelete_when_theUserKeepsTheirOwnDeleteOfARowTheServerStillHolds() {
        // Given: keep mine must not resurrect it by re-queuing an UPSERT
        routineConflict(operation = "DELETE", serverVersion = 7, localPayload = null)

        // When
        resolveRoutine(keepMine = true)

        // Then
        val mutation = queued("ROUTINE", "r1")!!
        assertEquals(SyncOperation.DELETE, mutation.operation)
        assertEquals(7, mutation.baseVersion)
        assertNull(mutation.payload)
    }

    private fun seedDeletedConflict(
        operation: String = "UPSERT",
        serverVersion: Int? = 7,
        localPayload: String? = """{"name":"my name","exercises":[{"id":"child-1","exerciseId":"e1"}]}""",
    ) {
        mirror("ROUTINE", "r1", """{"name":"my name","version":3}""")
        routineConflict(
            reason = "DELETED",
            operation = operation,
            serverVersion = serverVersion,
            serverPayload = if (serverVersion == null) null else """{"name":"the tombstoned copy"}""",
            localPayload = localPayload,
        )
    }

    @Test
    fun should_removeTheLocalRow_when_theUserAcceptsTheDeletion() {
        for (version in listOf(7, null)) {
            // Given: a deletion needs no version to be accepted
            seedDeletedConflict(serverVersion = version)

            // When
            resolveRoutine(keepMine = false)

            // Then
            assertNull(mirrored("ROUTINE", "r1"))
            assertTrue(allQueued().isEmpty())
            assertEquals(0, conflictCount())
            assertTrue(deadLetters().isEmpty())
        }
    }

    @Test
    fun should_requeueTheWorkUnderAFreshId_when_theUserKeepsTheirOwnCopy() {
        for (version in listOf(7, null)) {
            // Given
            seedDeletedConflict(serverVersion = version)

            // When
            resolveRoutine(keepMine = true)

            // Then: the server refuses every write against a tombstone, so a new row keeps the work
            assertNull(queued("ROUTINE", "r1"))
            assertNull(mirrored("ROUTINE", "r1"))
            val mutation = allQueued().single()
            assertNotEquals("r1", mutation.entityId)
            assertEquals(SyncOperation.UPSERT, mutation.operation)
            assertNull(mutation.baseVersion)
            val payload = mutation.payload!!.jsonObject
            assertEquals("my name", payload.text("name"))
            val child = (payload["exercises"] as JsonArray).single().jsonObject
            assertNotEquals("child-1", child.text("id"))
            assertEquals("e1", child.text("exerciseId"))
            assertEquals("my name", mirrored("ROUTINE", mutation.entityId)!!.text("name"))
            assertTrue(deadLetters().isEmpty())
            runBlocking { db.outbox().delete("ROUTINE", mutation.entityId) }
        }
    }

    @Test
    fun should_queueNothing_when_theUserKeepsTheirOwnDeleteOfAnAlreadyDeletedRow() {
        // Given: both sides deleted it
        seedDeletedConflict(operation = "DELETE", localPayload = null)

        // When
        resolveRoutine(keepMine = true)

        // Then
        assertTrue(allQueued().isEmpty())
        assertNull(mirrored("ROUTINE", "r1"))
        assertEquals(0, conflictCount())
    }

    @Test
    fun should_deadLetterTheLocalCopy_when_theServerRefusedWithoutNamingAVersion() {
        // Given: both answers of a VERSION_MISMATCH are expressed as a version
        routineConflict(serverVersion = null, serverPayload = null)

        // When
        resolveRoutine(keepMine = true)

        // Then
        assertEquals(0, conflictCount())
        assertTrue(allQueued().isEmpty())
        val letter = deadLetters().single()
        assertEquals("VERSION_MISMATCH", letter.reason)
        assertTrue(letter.detail.contains("my name"))
    }

    @Test
    fun should_doNothing_when_noConflictIsQueuedForTheKey() {
        // Given / When
        resolve(keepMine = true, type = "ROUTINE", id = "does-not-exist", raisedAt = NOW, pendingClientUpdatedAt = null)

        // Then
        assertTrue(allQueued().isEmpty())
    }
}
