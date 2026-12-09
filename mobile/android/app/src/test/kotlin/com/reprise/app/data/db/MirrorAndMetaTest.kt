package com.reprise.app.data.db

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirrorAndMetaTest {
    private lateinit var db: RepriseDatabase

    @Before
    fun setUp() {
        db = inMemoryDb()
    }

    @After
    fun tearDown() = db.close()

    private fun row(
        id: String,
        updatedAt: String,
        deletedAt: String? = null,
        type: String = "PLACE",
    ) = MirrorEntity(type, id, updatedAt, deletedAt, """{"id":"$id"}""")

    @Test
    fun should_replaceTheRow_when_theSameEntityArrivesAgain() =
        runTest {
            // Given
            db.mirror().upsert(listOf(row("p1", "2026-08-10T06:00:00Z")))

            // When
            db.mirror().upsert(listOf(row("p1", "2026-08-10T07:00:00Z")))

            // Then
            assertEquals("2026-08-10T07:00:00Z", db.mirror().get("PLACE", "p1")!!.updatedAt)
        }

    @Test
    fun should_keepTypesApart_when_twoEntitiesShareAnId() =
        runTest {
            // Given / When
            db.mirror().upsert(
                listOf(
                    row("x", "2026-08-10T06:00:00Z", type = "PLACE"),
                    row("x", "2026-08-10T06:00:00Z", type = "ROUTINE"),
                ),
            )

            // Then
            db.mirror().delete("PLACE", "x")
            assertNull(db.mirror().get("PLACE", "x"))
            assertEquals("ROUTINE", db.mirror().get("ROUTINE", "x")!!.entityType)
        }

    @Test
    fun should_emitLiveRowsNewestFirstAndSkipTombstones_when_observed() =
        runTest {
            db.mirror().observe("PLACE").test {
                // Given / When / Then
                assertEquals(emptyList<String>(), awaitItem().map { it.id })
                db.mirror().upsert(listOf(row("old", "2026-08-10T06:00:00Z"), row("new", "2026-08-10T08:00:00Z")))
                assertEquals(listOf("new", "old"), awaitItem().map { it.id })
                db.mirror().upsert(listOf(row("old", "2026-08-10T09:00:00Z", deletedAt = "2026-08-10T09:00:00Z")))
                assertEquals(listOf("new"), awaitItem().map { it.id })
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_roundTripEveryField_when_metaIsWrittenAndRead() =
        runTest {
            // Given
            val meta =
                MetaEntity(
                    key = "sync",
                    cursor = "c1",
                    lastPulledAt = "2026-08-10T06:00:00Z",
                    lastCompletedPullAt = "2026-08-10T06:00:05Z",
                    serverTimeOffsetMs = -1200,
                    clientId = "device-1",
                    lastSyncFailedAt = "2026-08-10T05:00:00Z",
                    lastSyncError = "offline",
                    syncedTypes = "PLACE,ROUTINE",
                    lastUserId = "u1",
                    userEmail = "sam@example.com",
                    userDisplayName = "Sam",
                )

            // When
            db.meta().put(meta)

            // Then
            assertEquals(meta, db.meta().get("sync"))
        }

    @Test
    fun should_forgetEverything_when_metaIsCleared() =
        runTest {
            // Given
            db.meta().put(MetaEntity("sync", null, null, null, 0, "device-1", null, null, null, "u1"))

            // When
            db.meta().clear()

            // Then
            assertNull(db.meta().get("sync"))
        }
}
