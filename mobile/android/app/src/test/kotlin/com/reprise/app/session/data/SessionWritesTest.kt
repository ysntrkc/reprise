package com.reprise.app.session.data

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.sync.SyncRig
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType
import com.reprise.core.session.parseMirroredSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

/** Port of `web/src/features/session/writes.test.ts`, plus the in-flight rule from 55a's push. */
@RunWith(RobolectricTestRunner::class)
class SessionWritesTest {
    private val rig = SyncRig()
    private val db = rig.db
    private var syncs = 0
    private val writes = SessionWrites(db, rig.outbox, syncNow = { syncs++ }, mintId = { ID })

    @After
    fun tearDown() = rig.close()

    private fun draft(
        status: SessionStatus = SessionStatus.DRAFT,
        completedAt: String? = null,
        reopenedAt: String? = null,
        perceivedEffort: Int? = null,
        exercises: List<SessionExercise> = emptyList(),
    ) = Session(
        performedOn = "2026-08-27",
        placeId = PLACE_ID,
        status = status,
        completedAt = completedAt,
        reopenedAt = reopenedAt,
        perceivedEffort = perceivedEffort,
        exercises = exercises,
    )

    // A third decimal: numeric(6,2) would round it, so the server refuses it and so must the draft.
    private fun overPreciseWeight() =
        draft(
            exercises =
                listOf(
                    SessionExercise(
                        id = "018f0000-0000-7000-8000-00000000e8e5",
                        customName = "Squat",
                        orderIndex = 0,
                        kind = LoggingKind.STRENGTH,
                        bodyweight = false,
                        note = "belt on",
                        sets =
                            listOf(
                                ExerciseSet(
                                    id = "018f0000-0000-7000-8000-0000000005e7",
                                    setIndex = 0,
                                    setType = SetType.WORKING,
                                    reps = 5,
                                    weightKg = 20.251,
                                    perSide = false,
                                    completed = false,
                                ),
                            ),
                    ),
                ),
        )

    private suspend fun seed(
        session: Session,
        version: Int = 4,
    ) = db.mirror().upsert(
        listOf(
            MirrorEntity(
                "WORKOUT_SESSION",
                ID,
                "2026-08-27T09:00:00Z",
                null,
                Json
                    .encodeToString(Session.serializer(), session)
                    .let {
                        JsonObject(
                            Json.parseToJsonElement(it).jsonObject + ("version" to Json.parseToJsonElement("$version")),
                        )
                    }.toString(),
            ),
        ),
    )

    private suspend fun mirrored() = rig.mirrored("WORKOUT_SESSION", ID)

    private suspend fun queued() = rig.outbox.pendingFor("WORKOUT_SESSION", ID)

    private suspend inline fun <reified T : Throwable> assertRefused(crossinline block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("expected ${T::class.simpleName}, got $error", error is T)
    }

    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.takeIf { it.isString }?.content

    // --- create

    @Test
    fun should_writeTheMirrorAndTheOutboxTogether_when_creatingOffline() =
        runTest {
            // Given / When
            val id = writes.create(draft(), Instant.parse(NOW))

            // Then: the minted id, the row at version 0 in its document, the UPSERT queued, a sync asked for
            assertEquals(ID, id)
            val row = mirrored()!!
            assertEquals(0, row["version"]!!.jsonPrimitive.content.toInt())
            assertEquals("2026-08-27", row.text("performedOn"))
            assertEquals(NOW, db.mirror().get("WORKOUT_SESSION", ID)!!.updatedAt)
            val pending = queued()!!
            assertEquals("UPSERT", pending.operation.name)
            assertEquals(NOW, pending.clientUpdatedAt)
            assertEquals(NOW, pending.queuedAt)
            assertEquals(PLACE_ID, pending.payload!!.jsonObject.text("placeId"))
            assertFalse("the payload carries no mirror version", "version" in pending.payload!!.jsonObject)
            assertEquals(1, syncs)
        }

    @Test
    fun should_assertTheRowIsNew_when_itHasNeverBeenSynced() =
        runTest {
            // Given / When
            writes.create(draft(), Instant.parse(NOW))

            // Then: null, not 0, which would claim a server version never seen
            assertNull(queued()!!.baseVersion)
        }

    @Test
    fun should_mintAUuidV7_when_noIdSourceIsGiven() =
        runTest {
            // Given
            val real = SessionWrites(db, rig.outbox, syncNow = {})

            // When
            val id = real.create(draft(), Instant.parse(NOW))

            // Then: version nibble 7
            assertTrue(id, Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(id))
        }

    @Test
    fun should_writeNothingAtAll_when_theDraftIsInvalid() =
        runTest {
            // Given / When: BR-02, completed without a completion time
            assertRefused<IllegalArgumentException> {
                writes.create(
                    draft(status = SessionStatus.COMPLETED),
                    Instant.parse(NOW),
                )
            }

            // Then: a refused draft never reaches the outbox, nor the mirror, nor asks for a sync
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(mirrored())
            assertEquals(0, syncs)
        }

    @Test
    fun should_writeNothingAtAll_when_aSetWeightCannotBeStored() =
        runTest {
            // Given / When
            assertRefused<IllegalArgumentException> { writes.create(overPreciseWeight(), Instant.parse(NOW)) }

            // Then
            assertTrue(db.outbox().allOrdered().isEmpty())
            assertNull(mirrored())
        }

    // --- update

    @Test
    fun should_sendTheVersionTheFormWasFilledFrom_when_editing() =
        runTest {
            // Given: the mirror is at 4, the form was filled at 3
            seed(draft(), version = 4)

            // When
            writes.update(ID, draft().copy(performedOn = "2026-08-28"), Instant.parse(NOW), baseVersion = 3)

            // Then: the caller's version, never re-read
            assertEquals(3, queued()!!.baseVersion)
            assertEquals(3, mirrored()!!["version"]!!.jsonPrimitive.content.toInt())
            assertEquals("2026-08-28", mirrored()!!.text("performedOn"))
            assertEquals(1, syncs)
        }

    @Test
    fun should_refuse_when_theSessionIsNotInTheMirror() =
        runTest {
            // Given / When / Then
            assertRefused<IllegalStateException> { writes.update(ID, draft(), Instant.parse(NOW), baseVersion = 1) }
            assertNull(queued())
        }

    @Test
    fun should_refuseTheEdit_when_aCompletionLandedFirst() =
        runTest {
            // Given: a set edit built on the draft, queued behind the completion
            seed(draft(status = SessionStatus.COMPLETED, completedAt = NOW))

            // When
            val error =
                runCatching {
                    writes.update(ID, draft().copy(note = "late set"), Instant.parse(NOW), baseVersion = 4)
                }.exceptionOrNull()

            // Then: the session stays completed and nothing is queued
            assertEquals("The session is already completed", error?.message)
            assertNull(queued())
            assertEquals("COMPLETED", mirrored()!!.text("status"))
            assertEquals(NOW, mirrored()!!.text("completedAt"))
            assertEquals(0, syncs)
        }

    @Test
    fun should_writeNothingAtAll_when_anEditCannotBeStored() =
        runTest {
            // Given
            seed(draft())

            // When
            assertRefused<IllegalArgumentException> {
                writes.update(
                    ID,
                    overPreciseWeight(),
                    Instant.parse(NOW),
                    baseVersion = 4,
                )
            }

            // Then: the mirror keeps the stored copy
            assertNull(queued())
            assertEquals(4, mirrored()!!["version"]!!.jsonPrimitive.content.toInt())
            assertEquals(0, syncs)
        }

    @Test
    fun should_keepTheSaveQueued_when_itLandsWhileAnEarlierPushIsInFlight() =
        runTest {
            // Given: the create is on the wire, and the server will acknowledge it
            writes.create(draft(), Instant.parse(NOW))
            rig.pushAnswer(applied = listOf(ID))
            rig.gatePath = "/sync/push"

            // When: the user saves again before the answer arrives
            val pushing = async(Dispatchers.IO) { rig.engine.push(NOW) }
            withContext(Dispatchers.IO) { rig.entered.await(10, TimeUnit.SECONDS) }
            writes.update(ID, draft().copy(performedOn = "2026-08-28"), Instant.parse(LATER), baseVersion = 0)
            rig.release.countDown()
            pushing.await()

            // Then: acknowledging the create must not take the later save with it
            val pending = queued()!!
            assertEquals("2026-08-28", pending.payload!!.jsonObject.text("performedOn"))
            assertNull(pending.inFlightSince)
        }

    // --- complete

    @Test
    fun should_setTheStatusAndTheCompletionInstant_when_completingOffline() =
        runTest {
            // Given
            seed(draft())

            // When
            writes.complete(ID, Instant.parse(NOW), baseVersion = 4, perceivedEffort = 8)

            // Then
            val payload = queued()!!.payload!!.jsonObject
            assertEquals("COMPLETED", payload.text("status"))
            assertEquals(NOW, payload.text("completedAt"))
            assertEquals("8", payload["perceivedEffort"]!!.jsonPrimitive.content)
            assertEquals(4, queued()!!.baseVersion)
            assertEquals("COMPLETED", mirrored()!!.text("status"))
            assertEquals(1, syncs)
        }

    @Test
    fun should_leaveTheExistingEffort_when_noneIsSupplied() =
        runTest {
            // Given
            seed(draft(perceivedEffort = 6))

            // When
            writes.complete(ID, Instant.parse(NOW), baseVersion = 4, perceivedEffort = null)

            // Then
            assertEquals(
                "6",
                queued()!!
                    .payload!!
                    .jsonObject["perceivedEffort"]!!
                    .jsonPrimitive.content,
            )
        }

    @Test
    fun should_keepAPendingReopenStamp_when_reCompletingBeforeSync() =
        runTest {
            // Given: a reopen not yet pushed
            seed(draft(reopenedAt = EARLIER))

            // When
            writes.complete(ID, Instant.parse(NOW), baseVersion = 4, perceivedEffort = null)

            // Then: the server still judges the reopen it has not seen
            assertEquals(EARLIER, queued()!!.payload!!.jsonObject.text("reopenedAt"))
        }

    @Test
    fun should_refuse_when_completingASessionThatIsNotThere() =
        runTest {
            assertRefused<IllegalStateException> {
                writes.complete(ID, Instant.parse(NOW), baseVersion = 1, perceivedEffort = null)
            }
        }

    @Test
    fun should_refuse_when_theMirroredRowIsNotASession() =
        runTest {
            // Given
            db.mirror().upsert(listOf(MirrorEntity("WORKOUT_SESSION", ID, NOW, null, """{"performedOn":42}""")))

            // When / Then
            assertRefused<IllegalStateException> {
                writes.complete(ID, Instant.parse(NOW), baseVersion = 1, perceivedEffort = null)
            }
            assertNull(queued())
        }

    // --- reopen

    @Test
    fun should_allow_when_theSessionCompletedFortySevenHoursAgo() {
        assertTrue(canReopen("2026-08-25T11:00:00Z", Instant.parse(NOW)))
    }

    @Test
    fun should_allow_when_theSessionCompletedExactlyFortyEightHoursAgo() {
        assertTrue(canReopen("2026-08-25T10:00:00Z", Instant.parse(NOW)))
    }

    @Test
    fun should_refuse_when_theSessionCompletedFortyNineHoursAgo() {
        assertFalse(canReopen("2026-08-25T09:00:00Z", Instant.parse(NOW)))
    }

    @Test
    fun should_refuse_when_thereIsNoCompletionInstantAtAll() {
        assertFalse(canReopen(null, Instant.parse(NOW)))
        assertFalse(canReopen("not a time", Instant.parse(NOW)))
    }

    @Test
    fun should_clearTheCompletionAndStampTheReopen_when_reopeningInsideTheWindow() =
        runTest {
            // Given
            seed(draft(status = SessionStatus.COMPLETED, completedAt = EARLIER))

            // When
            writes.reopen(ID, Instant.parse(NOW), baseVersion = 4)

            // Then
            val payload = queued()!!.payload!!.jsonObject
            assertEquals("DRAFT", payload.text("status"))
            assertNull(payload.text("completedAt"))
            assertEquals(NOW, payload.text("reopenedAt"))
            assertEquals(4, queued()!!.baseVersion)
            assertEquals(SessionStatus.DRAFT, parseMirroredSession(mirrored()!!)!!.status)
            assertEquals(1, syncs)
        }

    @Test
    fun should_keepTheFirstUnsyncedReopen_when_reopeningAgainBeforeSync() =
        runTest {
            // Given: reopened at EARLIER, completed again, not yet pushed
            seed(draft(status = SessionStatus.COMPLETED, completedAt = "2026-08-27T09:30:00Z", reopenedAt = EARLIER))

            // When
            writes.reopen(ID, Instant.parse(NOW), baseVersion = 4)

            // Then
            assertEquals(EARLIER, queued()!!.payload!!.jsonObject.text("reopenedAt"))
        }

    @Test
    fun should_refuseAndQueueNothing_when_theWindowHasPassed() =
        runTest {
            // Given: completed 49 hours ago
            seed(draft(status = SessionStatus.COMPLETED, completedAt = "2026-08-25T09:00:00Z"))

            // When / Then
            assertRefused<IllegalStateException> { writes.reopen(ID, Instant.parse(NOW), baseVersion = 4) }
            assertNull(queued())
            assertEquals("COMPLETED", mirrored()!!.text("status"))
            assertEquals(0, syncs)
        }

    @Test
    fun should_refuse_when_reopeningASessionThatIsNotThere() =
        runTest {
            assertRefused<IllegalStateException> { writes.reopen(ID, Instant.parse(NOW), baseVersion = 1) }
        }

    // --- delete

    @Test
    fun should_queueTheDeleteWithTheRowsOwnVersion_when_deletingASyncedSession() =
        runTest {
            // Given
            seed(draft(), version = 4)

            // When
            writes.delete(ID, Instant.parse(NOW))

            // Then: the row is gone locally, the DELETE carries the row's version
            assertNull(db.mirror().get("WORKOUT_SESSION", ID))
            val pending = queued()!!
            assertEquals("DELETE", pending.operation.name)
            assertEquals(4, pending.baseVersion)
            assertNull(pending.payload)
            assertEquals(NOW, pending.clientUpdatedAt)
            assertEquals(1, syncs)
        }

    @Test
    fun should_doNothing_when_theSessionIsAlreadyGone() =
        runTest {
            // Given / When
            writes.delete(ID, Instant.parse(NOW))

            // Then
            assertNull(queued())
            assertEquals(0, syncs)
        }

    @Test
    fun should_dropBothSides_when_deletingASessionThatNeverSynced() =
        runTest {
            // Given
            writes.create(draft(), Instant.parse(NOW))

            // When
            writes.delete(ID, Instant.parse(LATER))

            // Then: nothing reached the server, so nothing is sent
            assertNull(queued())
            assertNull(db.mirror().get("WORKOUT_SESSION", ID))
        }

    private companion object {
        const val ID = "018f0000-0000-7000-8000-00000000000a"
        const val PLACE_ID = "018f0000-0000-7000-8000-0000000000f2"
        const val EARLIER = "2026-08-27T08:00:00Z"
        const val NOW = "2026-08-27T10:00:00Z"
        const val LATER = "2026-08-27T10:05:00Z"
    }
}
