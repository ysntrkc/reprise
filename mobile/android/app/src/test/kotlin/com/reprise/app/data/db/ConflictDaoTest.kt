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
class ConflictDaoTest {
    private lateinit var db: RepriseDatabase

    @Before
    fun setUp() {
        db = inMemoryDb()
    }

    @After
    fun tearDown() = db.close()

    private fun conflict(
        id: String,
        raisedAt: String,
        serverVersion: Int? = 3,
    ) = ConflictEntity(
        "ROUTINE",
        id,
        "VERSION_MISMATCH",
        "UPSERT",
        serverVersion,
        """{"name":"theirs"}""",
        """{"name":"mine"}""",
        raisedAt,
    )

    @Test
    fun should_keepOneConflictPerEntity_when_theSameRowIsRefusedAgain() =
        runTest {
            // Given
            db.conflicts().put(conflict("r1", "2026-08-26T10:00:00Z", serverVersion = 3))

            // When
            db.conflicts().put(conflict("r1", "2026-08-26T11:00:00Z", serverVersion = 4))

            // Then
            assertEquals(4, db.conflicts().get("ROUTINE", "r1")!!.serverVersion)
            db.conflicts().observe().test {
                assertEquals(1, awaitItem().size)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_recordNull_when_theServerNamedNoVersion() =
        runTest {
            // Given / When
            db.conflicts().put(conflict("r1", "2026-08-26T10:00:00Z", serverVersion = null))

            // Then: 0 is a real version, so unknown must stay distinct from it
            assertNull(db.conflicts().get("ROUTINE", "r1")!!.serverVersion)
        }

    @Test
    fun should_emitOldestFirst_when_conflictsAreObserved() =
        runTest {
            db.conflicts().observe().test {
                assertEquals(0, awaitItem().size)
                db.conflicts().put(conflict("late", "2026-08-26T12:00:00Z"))
                awaitItem()
                db.conflicts().put(conflict("early", "2026-08-26T09:00:00Z"))
                assertEquals(listOf("early", "late"), awaitItem().map { it.entityId })
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_removeTheConflict_when_theUserResolvesIt() =
        runTest {
            // Given
            db.conflicts().put(conflict("r1", "2026-08-26T10:00:00Z"))

            // When
            db.conflicts().delete("ROUTINE", "r1")

            // Then
            assertNull(db.conflicts().get("ROUTINE", "r1"))
        }

    @Test
    fun should_listDeadLettersOldestFirstAndDeleteOne_when_theUserDismissesIt() =
        runTest {
            // Given
            db.deadLetters().insert(
                DeadLetterEntity(
                    entityType = "ROUTINE",
                    entityId = "a",
                    reason = "MALFORMED",
                    detail = "d",
                    raisedAt = "2026-08-26T11:00:00Z",
                ),
            )
            db.deadLetters().insert(
                DeadLetterEntity(
                    entityType = "UNKNOWN",
                    entityId = "b",
                    reason = "MALFORMED",
                    detail = "d",
                    raisedAt = "2026-08-26T10:00:00Z",
                ),
            )

            db.deadLetters().observe().test {
                // When / Then
                val all = awaitItem()
                assertEquals(listOf("b", "a"), all.map { it.entityId })
                db.deadLetters().delete(all.first().id)
                assertEquals(listOf("a"), awaitItem().map { it.entityId })
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_countDeadLetters_when_observed() =
        runTest {
            db.deadLetters().observeCount().test {
                // Given / When / Then
                assertEquals(0, awaitItem())
                db.deadLetters().insert(
                    DeadLetterEntity(
                        entityType = "ROUTINE",
                        entityId = "a",
                        reason = "R",
                        detail = "d",
                        raisedAt = "t",
                    ),
                )
                assertEquals(1, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
}
