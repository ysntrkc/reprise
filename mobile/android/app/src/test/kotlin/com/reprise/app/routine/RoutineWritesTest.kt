package com.reprise.app.routine

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.sync.SyncRig
import com.reprise.app.data.sync.conflict
import com.reprise.app.data.sync.routine
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.parseRoutine
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class RoutineWritesTest {
    private val db = inMemoryDb()
    private val outbox = OutboxRepository(db)
    private var syncs = 0
    private var minted = 0
    private val writes =
        RoutineWrites(db, outbox, syncNow = {
            syncs++
        }, mintId = { "018f0000-0000-7000-8000-${(++minted).toString().padStart(12, '0')}" })
    private val drafts = RoutineDraftStore(db.prefs())
    private val now = Instant.parse("2026-11-19T10:00:00Z")
    private val draft =
        RoutineDraft(
            "Push",
            exercises =
                listOf(
                    RoutineEntry(
                        ENTRY,
                        customName = "Press",
                        orderIndex = 3,
                        kind = LoggingKind.STRENGTH,
                        targetRestSeconds = -2.0,
                    ),
                ),
        )

    @After
    fun tearDown() = db.close()

    @Test
    fun should_commitTheSanitizedMirrorAndCreateTogether_when_creatingOffline() =
        runTest {
            // Given / When
            val id = writes.create(draft, now)
            // Then
            val pending = outbox.pendingFor("ROUTINE", id)!!
            val payload = pending.payload!!.jsonObject
            assertNull(pending.baseVersion)
            assertEquals(now.toString(), pending.clientUpdatedAt)
            assertEquals("UPSERT", pending.operation.name)
            assertEquals("true", payload["perSetTargets"].toString())
            assertEquals(id, payload["id"]!!.jsonPrimitive.content)
            val saved = parseRoutine(mirrored(id)!!)
            assertEquals(0, saved.exercises.single().orderIndex)
            assertNull(saved.exercises.single().targetRestSeconds)
            assertEquals(1, syncs)
        }

    @Test
    fun should_raiseAConflict_when_aPullLandsAfterTheEditorOpened() =
        runTest {
            val rig = SyncRig()
            try {
                // Given: editor opened version 2, then the mirror receives version 3
                rig.seed("ROUTINE", ID, routine(ID, version = 3, name = "Pulled"))
                val writes = RoutineWrites(rig.db, rig.outbox, syncNow = {})
                // When
                writes.update(ID, draft, now, basedOnVersion = 2)
                // Then: assert the version the user saw, never silently overwrite the pulled version
                assertEquals(2, rig.outbox.pendingFor("ROUTINE", ID)!!.baseVersion)
                rig.pushAnswer(conflicts = listOf(conflict(ID, "VERSION_MISMATCH", serverVersion = 3)))
                rig.engine.push(now.toString())
                assertEquals(
                    "VERSION_MISMATCH",
                    rig.db
                        .conflicts()
                        .get("ROUTINE", ID)!!
                        .reason,
                )
                assertTrue(
                    rig
                        .pushBodies()
                        .single()
                        .toString()
                        .contains("\"baseVersion\":2"),
                )
            } finally {
                rig.close()
            }
        }

    @Test
    fun should_assertTheEditorsVersion_when_theMirrorHasAdvanced() =
        runTest {
            // Given
            seed(ID, routine(ID, version = 7))
            // When
            writes.update(ID, draft, now, basedOnVersion = 2)
            // Then
            assertEquals(2, outbox.pendingFor("ROUTINE", ID)!!.baseVersion)
        }

    @Test
    fun should_keepTheCreateAssertion_when_updatingBeforeTheFirstPush() =
        runTest {
            // Given
            val id = writes.create(draft, now)
            // When
            writes.update(id, draft.copy(name = "Changed"), now, basedOnVersion = 0)
            // Then
            val pending = outbox.pendingFor("ROUTINE", id)!!
            assertNull(pending.baseVersion)
            assertEquals(
                "Changed",
                pending.payload!!
                    .jsonObject["name"]!!
                    .jsonPrimitive.content,
            )
        }

    @Test
    fun should_writeNothing_when_aPlaceIdIsInvalid() =
        runTest {
            // Given / When
            val failure = runCatching { writes.create(draft.copy(placeId = "gym"), now) }.exceptionOrNull()
            // Then
            assertTrue(failure is IllegalArgumentException)
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(db.mirror().get("ROUTINE", "018f0000-0000-7000-8000-000000000001"))
            assertEquals(0, syncs)
        }

    @Test
    fun should_preserveTheMirror_when_anInvalidUpdateIsRefused() =
        runTest {
            // Given
            val original = routine(ID)
            seed(ID, original)
            // When
            val failure = runCatching { writes.update(ID, draft.copy(placeId = "gym"), now, 2) }.exceptionOrNull()
            // Then
            assertTrue(failure is IllegalArgumentException)
            assertEquals(original, mirrored(ID))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals(0, syncs)
        }

    @Test
    fun should_pickAuthoredFieldsAndFreshIds_when_duplicatingAPulledDocument() =
        runTest {
            // Given: server-owned fields accompany the authored draft
            val document =
                JsonObject(
                    com.reprise.core.routine
                        .routineDocument(draft) +
                        mapOf(
                            "id" to JsonPrimitive(ID),
                            "version" to JsonPrimitive(7),
                            "archived" to JsonPrimitive(true),
                            "createdAt" to JsonPrimitive("old"),
                            "updatedAt" to JsonPrimitive("old"),
                            "clientUpdatedAt" to JsonPrimitive("old"),
                            "originRoutineId" to JsonPrimitive("source"),
                        ),
                )
            seed(ID, document)
            // When
            val id = writes.duplicate(ID, now)
            // Then
            val pending = outbox.pendingFor("ROUTINE", id)!!
            val payload = pending.payload!!.jsonObject
            assertNotEquals(ID, id)
            assertEquals(id, payload["id"]!!.jsonPrimitive.content)
            assertEquals("Push (copy)", payload["name"]!!.jsonPrimitive.content)
            assertEquals("false", payload["archived"].toString())
            for (key in listOf("version", "createdAt", "updatedAt", "clientUpdatedAt", "originRoutineId")) {
                assertFalse(
                    key,
                    key in payload,
                )
            }
            assertNotEquals(ENTRY, parseRoutine(payload).exercises.single().id)
            assertNull(pending.baseVersion)
            assertEquals(document, mirrored(ID))
        }

    @Test
    fun should_useTheRowsVersion_when_deleting() =
        runTest {
            // Given
            seed(ID, routine(ID, version = 7))
            // When
            writes.delete(ID, now)
            // Then
            val pending = outbox.pendingFor("ROUTINE", ID)!!
            assertEquals(7, pending.baseVersion)
            assertEquals("DELETE", pending.operation.name)
            assertNull(pending.payload)
            assertNull(db.mirror().get("ROUTINE", ID))
            assertEquals(1, syncs)
        }

    @Test
    fun should_doNothing_when_deletingAnAbsentRoutine() =
        runTest {
            // Given / When
            writes.delete(ID, now)
            // Then
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals(0, syncs)
        }

    @Test
    fun should_dropThePendingCreate_when_deletingANeverSyncedRoutine() =
        runTest {
            // Given
            val id = writes.create(draft, now)
            // When
            writes.delete(id, now)
            // Then
            assertNull(db.mirror().get("ROUTINE", id))
            assertNull(outbox.pendingFor("ROUTINE", id))
        }

    @Test
    fun should_refuse_when_updatingOrDuplicatingAnAbsentRoutine() =
        runTest {
            // Given / When / Then
            assertTrue(runCatching { writes.update(ID, draft, now, 2) }.exceptionOrNull() is IllegalStateException)
            assertTrue(runCatching { writes.duplicate(ID, now) }.exceptionOrNull() is IllegalStateException)
            assertEquals(0, syncs)
        }

    @Test
    fun should_composeASessionOffline_when_savingAsRoutine() =
        runTest {
            // Given / When
            val id = writes.saveFromSession(session(), " From session ", now)
            // Then
            val saved =
                parseRoutine(
                    outbox
                        .pendingFor("ROUTINE", id)!!
                        .payload!!
                        .jsonObject,
                )
            assertEquals("From session", saved.name)
            assertEquals("Press", saved.exercises.single().customName)
            assertNotEquals(ENTRY, saved.exercises.single().id)
        }

    @Test
    fun should_keepTheTombstoneAndDraft_when_theRoutineWasDeletedAfterOpeningTheUpdate() =
        runTest {
            // Given
            val original = routine(ID)
            drafts.write(ID, draft, 2)
            db.mirror().upsert(listOf(MirrorEntity("ROUTINE", ID, now.toString(), now.toString(), original.toString())))

            // When
            val failure =
                runCatching {
                    writes.updateFromSession(
                        ID,
                        parseRoutine(original),
                        session(),
                        now,
                        2,
                    )
                }.exceptionOrNull()

            // Then
            assertTrue(failure is IllegalStateException)
            assertNotNull(db.mirror().get("ROUTINE", ID)?.deletedAt)
            assertNotNull(drafts.read(ID))
            assertTrue(db.outbox().allOrdered().isEmpty())
        }

    @Test
    fun should_keepTheStoredDraft_when_theSessionUpdateFailsSanitizing() =
        runTest {
            // Given
            seed(ID, routine(ID))
            drafts.write(ID, draft, 2)
            // When
            val failure =
                runCatching {
                    writes.updateFromSession(ID, draft.copy(placeId = "gym"), session(), now, 2)
                }.exceptionOrNull()
            // Then
            assertTrue(failure is IllegalArgumentException)
            assertNotNull(drafts.read(ID))
            assertEquals(routine(ID), mirrored(ID))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals(0, syncs)
        }

    @Test
    fun should_rollBackTheMirror_when_enqueueFails() =
        runTest {
            // Given: simulate a database write failure after the mirror upsert
            db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER refuse_outbox BEFORE INSERT ON outbox BEGIN SELECT RAISE(ABORT, 'outbox unavailable'); END",
            )
            // When
            val failure = runCatching { writes.create(draft, now) }.exceptionOrNull()
            // Then
            assertNotNull(failure)
            assertNull(mirrored("018f0000-0000-7000-8000-000000000001"))
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertEquals(0, syncs)
        }

    @Test
    fun should_clearOnlyThatRoutinesDraft_when_updatingFromSession() =
        runTest {
            // Given
            seed(ID, routine(ID, version = 7))
            drafts.write(ID, draft, 2)
            drafts.write("new", draft, null)
            // When
            writes.updateFromSession(ID, parseRoutine(routine(ID)), session(), now, basedOnVersion = 2)
            // Then
            assertNull(drafts.read(ID))
            assertNotNull(drafts.read("new"))
            val pending = outbox.pendingFor("ROUTINE", ID)!!
            assertEquals(2, pending.baseVersion)
            assertEquals("Press", parseRoutine(pending.payload!!.jsonObject).exercises.single().customName)
            assertEquals(1, syncs)
        }

    private suspend fun seed(
        id: String,
        data: JsonObject,
    ) = db.mirror().upsert(listOf(MirrorEntity("ROUTINE", id, now.toString(), null, data.toString())))

    private suspend fun mirrored(id: String) =
        db.mirror().get("ROUTINE", id)?.let {
            Json.parseToJsonElement(it.data).jsonObject
        }

    private fun session() =
        Session(
            performedOn = "2026-11-19",
            status = SessionStatus.COMPLETED,
            exercises =
                listOf(
                    SessionExercise(
                        id = ENTRY,
                        customName = "Press",
                        orderIndex = 0,
                        kind = LoggingKind.STRENGTH,
                        bodyweight = false,
                    ),
                ),
        )

    private companion object {
        const val ID = "018f0000-0000-7000-8000-00000000000a"
        const val ENTRY = "018f0000-0000-7000-8000-00000000000b"
    }
}
