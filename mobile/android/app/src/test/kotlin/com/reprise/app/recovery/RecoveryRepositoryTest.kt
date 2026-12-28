package com.reprise.app.recovery

import app.cash.turbine.test
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.recovery.StrengthAfterBreak
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class RecoveryRepositoryTest {
    private val db = inMemoryDb()

    @After
    fun tearDown() = db.close()

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun should_expireTheTodayCard_when_theClockMovesPast28DaysWithoutMirrorChanges() =
        runTest {
            // Given: the last completed session is exactly 28 days old.
            val initial = Instant.parse("2026-11-29T12:00:00Z")
            val clock = AtomicReference(initial)
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "WORKOUT_SESSION",
                        "old",
                        "2026-11-01T12:00:00Z",
                        null,
                        """{"status":"COMPLETED","performedOn":"2026-11-01","completedAt":"2026-11-01T12:00:00Z","exercises":[]}""",
                    ),
                ),
            )
            val repository = RecoveryRepository(MirrorReads(db.mirror()), clock::get, zone = { ZoneOffset.UTC })
            repository.recovery.test {
                assertTrue(awaitItem().hasRecentSession)

                // When
                clock.set(initial + 1.minutes)
                advanceTimeBy(60_000)

                // Then
                assertFalse(awaitItem().hasRecentSession)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun should_startTheStrengthEstimate_when_theClockReachesThreeWeeksOff() =
        runTest {
            // Given: one heavy single, twenty days before the clock in Istanbul.
            val initial = Instant.parse("2026-12-17T20:59:00Z")
            val clock = AtomicReference(initial)
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "WORKOUT_SESSION",
                        "press-day",
                        "2026-11-27T12:00:00Z",
                        null,
                        """{"status":"COMPLETED","performedOn":"2026-11-27","exercises":[{"exerciseId":"press",""" +
                            """"sets":[{"setType":"WORKING","completed":true,"weightKg":100,"reps":1}]}]}""",
                    ),
                ),
            )
            val repository =
                RecoveryRepository(MirrorReads(db.mirror()), clock::get, zone = { ZoneId.of("Europe/Istanbul") })
            repository.strengthAfterBreak("press").test {
                assertEquals(StrengthAfterBreak.None, awaitItem())

                // When: local midnight passes, making it twenty-one days.
                clock.set(initial + 1.minutes)
                advanceTimeBy(60_000)

                // Then
                assertEquals(
                    StrengthAfterBreak.Range(21, "2026-11-27", 100.0, "2026-11-27", 90, 100, 90.0, 100.0),
                    awaitItem(),
                )
                cancelAndIgnoreRemainingEvents()
            }
        }
}
