package com.reprise.app.data.sync

import com.reprise.app.data.api.ProblemException
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.mutation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Port of `web/src/db/sync.pull.test.ts`, case for case. */
@RunWith(RobolectricTestRunner::class)
class PullTest {
    private val rig = SyncRig()
    private val db = rig.db
    private val engine get() = rig.engine

    @After
    fun tearDown() = rig.close()

    private suspend fun meta() = db.meta().get(SYNC_META_KEY)

    private fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.content

    private suspend inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("expected ${T::class.simpleName}")
        error("unreachable")
    }

    private val entry =
        buildJsonObject {
            put("entityType", "SYMPTOM_ENTRY")
            put("id", "0199a1b2-c3d4-7000-8000-000000000011")
            put("occurredOn", "2026-09-23")
            put("bodyRegion", "REGION_ADDED_BY_A_NEWER_RELEASE")
            put("severity", 0)
            put("issueId", "0199a1b2-c3d4-7000-8000-000000000012")
            put("version", 2)
            put("updatedAt", NOW)
        }
    private val issue =
        buildJsonObject {
            put("entityType", "SYMPTOM_ISSUE")
            put("id", "0199a1b2-c3d4-7000-8000-000000000012")
            put("title", "Left knee")
            put("openedOn", "2026-09-20")
            put("version", 1)
            put("updatedAt", NOW)
        }

    // --- classifyChange

    @Test
    fun should_tellTheThreeSyncedTypesApart_when_thePayloadCarriesNoTypeTag() {
        assertEquals("WORKOUT_SESSION", classifyChange(buildJsonObject { put("performedOn", "2026-08-26") }))
        assertEquals("EXERCISE", classifyChange(buildJsonObject { put("primaryMuscles", JsonArray(emptyList())) }))
        assertEquals("ROUTINE", classifyChange(routine(typed = false)))
    }

    @Test
    fun should_returnNull_when_theShapeMatchesNothingKnown() {
        assertNull(classifyChange(buildJsonObject { put("id", "x") }))
    }

    // --- applyChange

    @Test
    fun should_beANoOp_when_theSameRowArrivesTwice() =
        runTest {
            // Given: the feed's safety lag re-delivers rows by design
            applyChange(db, routine())

            // When
            val second = applyChange(db, routine())

            // Then
            assertEquals(ApplyOutcome.SKIPPED_STALE, second)
        }

    @Test
    fun should_notOverwrite_when_theLocalRowHasAPendingMutation() =
        runTest {
            // Given: the local copy is the user's unsent work
            rig.seed("ROUTINE", "r1", buildJsonObject { put("name", "my unsent edit") })
            rig.outbox.enqueue(mutation(baseVersion = 1))

            // When
            val result = applyChange(db, routine(version = 9, name = "theirs"))

            // Then
            assertEquals(ApplyOutcome.SKIPPED_PENDING, result)
            assertEquals("my unsent edit", rig.mirrored("ROUTINE", "r1")!!.str("name"))
        }

    @Test
    fun should_storeTheRow_when_itIsNewerAndUncontested() =
        runTest {
            // Given / When
            val result = applyChange(db, routine(version = 4))

            // Then
            assertEquals(ApplyOutcome.APPLIED, result)
            assertEquals("4", rig.mirrored("ROUTINE", "r1")!!.str("version"))
        }

    @Test
    fun should_mirrorAPulledPlace_when_theFeedDeclaresIt() =
        runTest {
            // Given
            val change =
                buildJsonObject {
                    put("entityType", "PLACE")
                    put("id", "p1")
                    put("name", "Iron Vault")
                    put("archived", false)
                    put("version", 1)
                    put("updatedAt", "2026-09-05T10:00:00Z")
                }

            // When
            val outcome = applyChange(db, change)

            // Then
            assertEquals(ApplyOutcome.APPLIED, outcome)
            assertEquals("Iron Vault", rig.mirrored("PLACE", "p1")!!.str("name"))
        }

    // --- pull

    @Test
    fun should_storeTheCursor_when_thePageIsEmptyAndHasMoreIsFalse() =
        runTest {
            // Given
            rig.page(nextCursor = "C1")

            // When
            engine.pull(NOW)

            // Then
            assertEquals("C1", meta()!!.cursor)
            assertEquals(1, rig.pullRequests().size)
        }

    @Test
    fun should_leaveTheDeviceIdUnchanged_when_aPullWritesTheCursor() =
        runTest {
            // Given
            db.meta().put(MetaEntity(key = SYNC_META_KEY, clientId = "device-1"))
            rig.page()

            // When
            engine.pull(NOW)

            // Then
            assertEquals("device-1", meta()!!.clientId)
        }

    @Test
    fun should_stampTheGivenNow_when_aPullWritesTheCursor() =
        runTest {
            // Given
            rig.page(serverTime = "2026-08-26T10:05:02Z")

            // When
            engine.pull(NOW)

            // Then: and the offset is the server's clock against the caller's
            assertEquals(NOW, meta()!!.lastPulledAt)
            assertEquals(2000L, meta()!!.serverTimeOffsetMs)
        }

    @Test
    fun should_deadLetterTheChangeAndCountIt_when_aPulledPayloadMatchesNoKnownShape() =
        runTest {
            // Given
            rig.page(changes = listOf(buildJsonObject { put("id", "mystery") }))

            // When
            val result = engine.pull(NOW)

            // Then
            assertEquals(1, result.unclassified)
            val letter = db.deadLetters().all().single()
            assertEquals("UNKNOWN", letter.entityType)
            assertEquals("mystery", letter.entityId)
            assertEquals("MALFORMED", letter.reason)
            assertEquals("A pulled change matched no known entity shape and was not mirrored.", letter.detail)
        }

    @Test
    fun should_advanceTheCursor_when_aRowFailsToClassify() =
        runTest {
            // Given: unclassified is the end of the road and is recorded, so the feed moves on
            rig.page(changes = listOf(buildJsonObject { put("id", "mystery") }), nextCursor = "C1")

            // When
            engine.pull(NOW)

            // Then
            assertEquals("C1", meta()!!.cursor)
        }

    @Test
    fun should_notMirrorAChange_when_itCarriesNoId() =
        runTest {
            // Given: a known type, but nothing to key the row by
            val change =
                buildJsonObject {
                    put("entityType", "ROUTINE")
                    put("version", 1)
                }

            // When / Then: dead-lettered by the caller, never stored as the row "null"
            assertEquals(ApplyOutcome.UNCLASSIFIED, applyChange(db, change))
            assertNull(db.mirror().get("ROUTINE", "null"))
        }

    @Test
    fun should_returnUnsupported_when_theServerDeclaresATypeThisBundleDoesNotKnow() =
        runTest {
            assertEquals(ApplyOutcome.UNSUPPORTED, applyChange(db, buildJsonObject { put("entityType", "BODY_SCAN") }))
        }

    @Test
    fun should_notDeadLetterAndNotAdvanceTheCursor_when_theServerDeclaresAnUnknownType() =
        runTest {
            // Given
            db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0"))
            rig.page(changes = listOf(buildJsonObject { put("entityType", "BODY_SCAN") }), nextCursor = "C1")

            // When
            expect<StaleAppException> { engine.pull(NOW) }

            // Then
            assertEquals("C0", meta()!!.cursor)
            assertTrue(db.deadLetters().all().isEmpty())
        }

    @Test
    fun should_stillMirrorTheTypesItKnows_when_thePageAlsoCarriesAnUnknownType() =
        runTest {
            // Given
            rig.page(changes = listOf(buildJsonObject { put("entityType", "BODY_SCAN") }, routine()))

            // When
            expect<StaleAppException> { engine.pull(NOW) }

            // Then
            assertNotNull(rig.mirrored("ROUTINE", "r1"))
        }

    @Test
    fun should_stallRatherThanCrash_when_aDeletionNamesAnUnknownType() =
        runTest {
            // Given
            db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0"))
            rig.page(deletions = listOf(deletion(JsonPrimitive("BODY_SCAN"), "b1")), nextCursor = "C1")

            // When
            expect<StaleAppException> { engine.pull(NOW) }

            // Then
            assertEquals("C0", meta()!!.cursor)
        }

    @Test
    fun should_tellTheUserToUpdate_when_theAppIsTooOldToReadTheFeed() =
        runTest {
            // Given
            rig.page(changes = listOf(buildJsonObject { put("entityType", "BODY_SCAN") }))

            // When
            val failure = expect<StaleAppException> { engine.pull(NOW) }

            // Then: the remedy is the user's, and nothing is lost
            assertTrue(failure.message!!.contains("too old"))
            assertTrue(failure.message!!.contains("nothing has been lost"))
        }

    @Test
    fun should_walkTheFeedFromTheBeginning_when_runIsAskedForAFullResync() =
        runTest {
            // Given
            db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0"))
            rig.page()

            // When
            engine.run(full = true)

            // Then
            val url = rig.pullRequests().single().requestUrl!!
            assertEquals("true", url.queryParameter("full"))
            assertNull(url.queryParameter("cursor"))
        }

    @Test
    fun should_deadLetterRatherThanStall_when_theDeclaredTypeIsNotEvenAString() =
        runTest {
            // Given: a malformed response, which no update can fix
            rig.page(
                changes =
                    listOf(
                        buildJsonObject {
                            put("entityType", 7)
                            put("id", "x1")
                        },
                    ),
                nextCursor = "C1",
            )

            // When
            val result = engine.pull(NOW)

            // Then
            assertEquals(1, result.unclassified)
            assertEquals("C1", meta()!!.cursor)
            assertEquals(
                "x1",
                db
                    .deadLetters()
                    .all()
                    .single()
                    .entityId,
            )
        }

    @Test
    fun should_deadLetterRatherThanStall_when_aDeletionTypeIsNotEvenAString() =
        runTest {
            // Given
            rig.page(deletions = listOf(deletion(JsonNull, "x2")), nextCursor = "C1")

            // When
            val result = engine.pull(NOW)

            // Then
            assertEquals(1, result.unclassified)
            assertEquals(
                "x2",
                db
                    .deadLetters()
                    .all()
                    .single()
                    .entityId,
            )
            assertEquals("C1", meta()!!.cursor)
        }

    @Test
    fun should_keepPaging_when_hasMoreIsTrue() =
        runTest {
            // Given
            rig.page(nextCursor = "C1", hasMore = true).page(nextCursor = "C2")

            // When
            val result = engine.pull(NOW)

            // Then
            assertEquals(2, result.pages)
            assertEquals("C1", rig.pullRequests()[1].requestUrl!!.queryParameter("cursor"))
            assertEquals("C2", meta()!!.cursor)
        }

    @Test
    fun should_continueAFullResyncWithFullFalse_when_thereIsASecondPage() =
        runTest {
            // Given
            rig.page(nextCursor = "C1", hasMore = true).page(nextCursor = "C2")

            // When
            engine.pull(NOW, full = true)

            // Then: re-sending full=true would restart the walk forever
            val second = rig.pullRequests()[1].requestUrl!!
            assertNull(second.queryParameter("full"))
            assertEquals("C1", second.queryParameter("cursor"))
        }

    @Test
    fun should_removeTheLocalRow_when_aDeletionArrives() =
        runTest {
            // Given
            applyChange(db, routine())
            rig.page(deletions = listOf(deletion(JsonPrimitive("ROUTINE"), "r1")))

            // When
            engine.pull(NOW)

            // Then
            assertNull(rig.mirrored("ROUTINE", "r1"))
        }

    @Test
    fun should_leaveTheLocalRow_when_aDeletionArrivesForARowWithAPendingEdit() =
        runTest {
            // Given: the push will raise DELETED for the user; until then the row is their edit's trace
            applyChange(db, routine())
            rig.outbox.enqueue(mutation())
            rig.page(deletions = listOf(deletion(JsonPrimitive("ROUTINE"), "r1")))

            // When
            engine.pull(NOW)

            // Then
            assertNotNull(rig.mirrored("ROUTINE", "r1"))
        }

    @Test
    fun should_routeByTheDeclaredType_when_aChangeCarriesEntityType() =
        runTest {
            // Given: a place carries `equipment`, which the shape fallback would read as an exercise
            val place =
                buildJsonObject {
                    put("entityType", "PLACE")
                    put("id", "p1")
                    put("equipment", JsonArray(emptyList()))
                    put("version", 1)
                }

            // When
            applyChange(db, place)

            // Then
            assertNotNull(rig.mirrored("PLACE", "p1"))
            assertNull(rig.mirrored("EXERCISE", "p1"))
        }

    @Test
    fun should_stripTheEnvelopeKey_when_storingTheMirroredRow() =
        runTest {
            // Given / When: the mirrored data is replayed verbatim on push
            applyChange(db, routine())

            // Then
            assertFalse(rig.mirrored("ROUTINE", "r1")!!.containsKey("entityType"))
        }

    @Test
    fun should_stillApplyByShape_when_aChangeCarriesNoEntityType() =
        runTest {
            assertEquals(ApplyOutcome.APPLIED, applyChange(db, routine(typed = false)))
            assertNotNull(rig.mirrored("ROUTINE", "r1"))
        }

    @Test
    fun should_removeTheExerciseRow_when_aCatalogueTombstoneArrives() =
        runTest {
            // Given: exercises are pull-only, so there is never a pending edit to protect
            applyChange(
                db,
                buildJsonObject {
                    put("entityType", "EXERCISE")
                    put("id", "e1")
                    put("version", 1)
                },
            )
            rig.page(deletions = listOf(deletion(JsonPrimitive("EXERCISE"), "e1")))

            // When
            engine.pull(NOW)

            // Then
            assertNull(rig.mirrored("EXERCISE", "e1"))
        }

    @Test
    fun should_storeBothSymptomTypes_when_theFeedDeclaresThem() =
        runTest {
            // Given
            rig.page(changes = listOf(issue, entry))

            // When
            val result = engine.pull(NOW)

            // Then: a region newer than this app stays raw, so an older app still reads it
            assertEquals(2, result.applied)
            val stored = rig.mirrored("SYMPTOM_ENTRY", entry.str("id")!!)!!
            assertEquals("REGION_ADDED_BY_A_NEWER_RELEASE", stored.str("bodyRegion"))
            assertEquals(issue.str("id"), stored.str("issueId"))
            assertEquals("Left knee", rig.mirrored("SYMPTOM_ISSUE", issue.str("id")!!)!!.str("title"))
            val types =
                rig
                    .pullRequests()[0]
                    .requestUrl!!
                    .queryParameter("types")!!
                    .split(",")
            assertTrue(types.containsAll(listOf("SYMPTOM_ENTRY", "SYMPTOM_ISSUE")))
        }

    @Test
    fun should_keepTheChildLink_when_aPulledIssueTombstoneRemovesItsMirror() =
        runTest {
            // Given
            applyChange(db, issue)
            applyChange(db, entry)
            rig.page(deletions = listOf(deletion(JsonPrimitive("SYMPTOM_ISSUE"), issue.str("id")!!)))

            // When
            engine.pull(NOW)

            // Then: deleting an issue does not turn its symptoms into standalone entries
            assertNull(rig.mirrored("SYMPTOM_ISSUE", issue.str("id")!!))
            assertEquals(issue.str("id"), rig.mirrored("SYMPTOM_ENTRY", entry.str("id")!!)!!.str("issueId"))
        }

    // --- type negotiation

    @Test
    fun should_tellTheServerWhichTypesItCanRead_when_pulling() =
        runTest {
            // Given
            rig.page(nextCursor = "C1", hasMore = true).page()

            // When
            engine.pull(NOW)

            // Then: on every page, since a pull is stateless on the server
            rig.pullRequests().forEach {
                assertEquals(READABLE_TYPES.joinToString(","), it.requestUrl!!.queryParameter("types"))
            }
        }

    @Test
    fun should_recordTheTypeSetTheCursorWasBuiltUnder_when_aPullAdvancesTheCursor() =
        runTest {
            // Given
            rig.page()

            // When
            engine.pull(NOW)

            // Then
            assertEquals(READABLE_TYPES.joinToString(","), meta()!!.syncedTypes)
        }

    @Test
    fun should_forceAFullWalk_when_thisAppUnderstandsATypeTheLastWalkDidNot() =
        runTest {
            // Given: the cursor advanced past rows the server withheld
            db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0", syncedTypes = "ROUTINE"))
            rig.page()

            // When
            engine.pull(NOW)

            // Then
            val url = rig.pullRequests().single().requestUrl!!
            assertEquals("true", url.queryParameter("full"))
            assertNull(url.queryParameter("cursor"))
        }

    @Test
    fun should_continueIncrementally_when_theReadableTypeSetIsUnchanged() =
        runTest {
            // Given
            db.meta().put(
                MetaEntity(key = SYNC_META_KEY, cursor = "C0", syncedTypes = READABLE_TYPES.joinToString(",")),
            )
            rig.page()

            // When
            engine.pull(NOW)

            // Then
            val url = rig.pullRequests().single().requestUrl!!
            assertEquals("C0", url.queryParameter("cursor"))
            assertNull(url.queryParameter("full"))
        }

    @Test
    fun should_continueIncrementally_when_theDeviceHasNoRecordedTypeSet() =
        runTest {
            // Given: a cursor from before the negotiation skipped nothing
            db.meta().put(MetaEntity(key = SYNC_META_KEY, cursor = "C0"))
            rig.page()

            // When
            engine.pull(NOW)

            // Then
            assertEquals(
                "C0",
                rig
                    .pullRequests()
                    .single()
                    .requestUrl!!
                    .queryParameter("cursor"),
            )
        }

    @Test
    fun should_reportWhatTheServerWithheld_when_aPageNamesOmittedTypes() =
        runTest {
            // Given
            rig
                .page(nextCursor = "C1", hasMore = true, omittedTypes = JsonArray(listOf(JsonPrimitive("BODY_SCAN"))))
                .page(omittedTypes = JsonArray(listOf(JsonPrimitive("BODY_SCAN"), JsonPrimitive("SLEEP"))))

            // When
            val result = engine.pull(NOW)

            // Then: each named once
            assertEquals(listOf("BODY_SCAN", "SLEEP"), result.omittedTypes)
        }

    @Test
    fun should_reportNothingWithheld_when_theServerIsTooOldToSendTheField() =
        runTest {
            rig.page()
            assertEquals(emptyList<String>(), engine.pull(NOW).omittedTypes)
        }

    @Test
    fun should_ignoreAMalformedOmittedTypes_when_theServerSendsSomethingElse() =
        runTest {
            // Given
            rig
                .page(omittedTypes = JsonArray(listOf(JsonPrimitive(7), JsonPrimitive("SLEEP"))))
                .page(omittedTypes = JsonPrimitive("SLEEP"))

            // When
            val result = engine.pull(NOW)

            // Then
            assertEquals(listOf("SLEEP"), result.omittedTypes)
        }

    @Test
    fun should_passWhatWasWithheldToTheCaller_when_runCompletes() =
        runTest {
            // Given
            rig.page(omittedTypes = JsonArray(listOf(JsonPrimitive("BODY_SCAN"))))

            // When
            val outcome = engine.run()!!

            // Then
            assertEquals(listOf("BODY_SCAN"), outcome.omittedTypes)
        }

    @Test
    fun should_markCompletedOnlyAtEndOfFeed_when_aWalkStopsPartway() =
        runTest {
            // Given: the second page fails
            rig.page(nextCursor = "C1", hasMore = true).failPull(503)

            // When
            expect<ProblemException> { engine.pull(NOW) }

            // Then: the first page's cursor is kept, but the walk never reached the end
            assertEquals("C1", meta()!!.cursor)
            assertEquals(NOW, meta()!!.lastPulledAt)
            assertNull(meta()!!.lastCompletedPullAt)
        }

    @Test
    fun should_markCompleted_when_theWalkReachesTheEnd() =
        runTest {
            rig.page(nextCursor = "C1", hasMore = true).page(nextCursor = "C2")
            engine.pull(NOW)
            assertEquals(NOW, meta()!!.lastCompletedPullAt)
        }

    @Test
    fun should_preservePreviousCompletion_when_aLaterPullFailsPartway() =
        runTest {
            // Given
            db.meta().put(
                MetaEntity(key = SYNC_META_KEY, cursor = "C0", lastPulledAt = "before", lastCompletedPullAt = "before"),
            )
            rig.page(nextCursor = "C1", hasMore = true).failPull(503)

            // When
            expect<ProblemException> { engine.pull(NOW) }

            // Then
            assertEquals("before", meta()!!.lastCompletedPullAt)
        }
}
