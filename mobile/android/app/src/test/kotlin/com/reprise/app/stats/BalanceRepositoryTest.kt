package com.reprise.app.stats

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.reprise.app.data.db.MetaEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.PrefEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.sync.SYNC_META_KEY
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.settings.Preferences
import com.reprise.core.balance.BalanceWindow
import com.reprise.core.balance.RankedMuscle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class BalanceRepositoryTest {
    private lateinit var db: RepriseDatabase

    @Before
    fun setUp() {
        db = inMemoryDb()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun should_updateTheBars_when_aCompletedSessionIsMirrored() =
        runTest {
            // Given
            db.mirror().upsert(listOf(exercise()))

            repository().state.test {
                assertEquals(0, awaitReady().balance.sessionsCounted)

                // When: Nov 15 is exactly seven calendar days back in Istanbul, six in UTC.
                db.mirror().upsert(listOf(session(), session("old", "2026-11-15")))

                // Then
                val balance = (awaitItem() as BalanceState.Ready).balance
                assertEquals(1, balance.sessionsCounted)
                assertEquals(listOf(RankedMuscle("chest", 1.0)), balance.ranked)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_moveTheWindowAtLocalMidnight_when_noMirrorRowsChange() =
        runTest {
            // Given: Nov 16 is the first included day on Nov 22 in Istanbul.
            db.mirror().upsert(listOf(exercise(), session(performedOn = "2026-11-16")))
            val now = AtomicReference(Instant.parse("2026-11-22T20:59:59.900Z"))

            repository(clock = now::get).state.test {
                assertEquals(1, awaitReady().balance.sessionsCounted)

                // When
                now.set(Instant.parse("2026-11-22T21:00:00Z"))

                // Then
                assertEquals(0, (awaitItem() as BalanceState.Ready).balance.sessionsCounted)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_attributeOldSets_when_aCustomExerciseHasBeenDeleted() =
        runTest {
            // Given
            db.mirror().upsert(listOf(exercise(deletedAt = NOW), session(), session("deleted", deletedAt = NOW)))

            // When
            repository().state.test {
                val balance = awaitReady().balance

                // Then
                assertEquals(1, balance.sessionsCounted)
                assertEquals(listOf(RankedMuscle("chest", 1.0)), balance.ranked)
                assertEquals(0.0, balance.unattributedSetsPerWeek, 0.0)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_restoreTheWindow_when_theRepositoryIsRecreated() =
        runTest {
            // Given
            db.mirror().upsert(listOf(exercise(), session(performedOn = "2026-11-08")))
            val original = repository()

            // When
            original.setWindow(BalanceWindow.TWENTY_EIGHT_DAYS)

            // Then
            repository().state.test {
                val ready = awaitReady()
                assertEquals(BalanceWindow.TWENTY_EIGHT_DAYS, ready.window)
                assertEquals(listOf(RankedMuscle("chest", 0.25)), ready.balance.ranked)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_useSevenDays_when_theStoredWindowIsUnknown() =
        runTest {
            // Given
            db.prefs().put(PrefEntity("balanceWindow", "14"))

            // When
            repository().state.test {
                // Then
                assertEquals(BalanceWindow.SEVEN_DAYS, awaitReady().window)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun should_reportNeverSynced_when_theLastPullIsMissing() =
        runTest {
            // Given
            db.meta().put(MetaEntity(SYNC_META_KEY))

            repository().state.test {
                // When / Then
                assertNull(awaitReady().lastPulledAt)
                db.meta().put(MetaEntity(SYNC_META_KEY, lastPulledAt = NOW))
                assertEquals(NOW, (awaitItem() as BalanceState.Ready).lastPulledAt)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private suspend fun ReceiveTurbine<BalanceState>.awaitReady(): BalanceState.Ready {
        assertEquals(BalanceState.Loading, awaitItem())
        return awaitItem() as BalanceState.Ready
    }

    private fun repository(clock: () -> Instant = { Instant.parse(NOW) }) =
        BalanceRepository(
            MirrorReads(db.mirror()),
            Preferences(db.prefs()),
            db.meta(),
            clock = clock,
            zone = { ZoneId.of("Europe/Istanbul") },
        )

    private fun exercise(deletedAt: String? = null) =
        MirrorEntity("EXERCISE", "custom", NOW, deletedAt, """{"primaryMuscles":["chest"]}""")

    private fun session(
        id: String = "session",
        performedOn: String = "2026-11-22",
        deletedAt: String? = null,
    ) = MirrorEntity(
        "WORKOUT_SESSION",
        id,
        NOW,
        deletedAt,
        """
        {"status":"COMPLETED","performedOn":"$performedOn",
         "exercises":[{"exerciseId":"custom","sets":[{"setType":"WORKING","completed":true}]}]}
        """.trimIndent(),
    )

    companion object {
        private const val NOW = "2026-11-21T22:30:00Z"
    }
}
