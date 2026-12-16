package com.reprise.app.reminder

import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.settings.Preferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val NOON = Instant.parse("2026-12-16T12:00:00Z")

/** Spec §8: the hint shows on a Xiaomi-family phone whose background work ran late, until dismissed. */
@RunWith(RobolectricTestRunner::class)
class BackgroundLimitsTest {
    private lateinit var db: RepriseDatabase
    private lateinit var prefs: Preferences

    @Before
    fun setUp() {
        db = inMemoryDb()
        prefs = Preferences(db.prefs())
    }

    @After
    fun tearDown() = db.close()

    private var signedIn = true

    private fun limits(manufacturer: String) = BackgroundLimits(prefs, manufacturer) { signedIn }

    private suspend fun shown(limits: BackgroundLimits) = limits.showHint.first()

    @Test
    fun should_recogniseTheXiaomiFamily_when_theManufacturerIsXiaomiRedmiOrPoco() {
        // Given / When / Then
        for (name in listOf("Xiaomi", "xiaomi", "Redmi", "POCO", "Poco")) assertTrue(name, isXiaomiFamily(name))
        for (name in listOf("samsung", "Google", "OnePlus", "", "Xiaomi Inc")) assertFalse(name, isXiaomiFamily(name))
    }

    @Test
    fun should_judgeTheSyncLate_only_whenMoreThanThreePeriodsPassedSinceTheLastRunOrBackgrounding() {
        // Given
        val now = NOON.toEpochMilliseconds()
        val ago45 = now - 45.minutes.inWholeMilliseconds
        val ago46 = now - 46.minutes.inWholeMilliseconds

        // When / Then
        assertFalse(syncLapsed(ago45, null, now))
        assertTrue(syncLapsed(ago46, null, now))
        // The time the app spent in the foreground is not the system's fault: the later mark counts.
        assertFalse(syncLapsed(ago46, now - 5.minutes.inWholeMilliseconds, now))
        assertTrue(syncLapsed(null, ago46, now))
        // Nothing known yet means nothing late.
        assertFalse(syncLapsed(null, null, now))
    }

    @Test
    fun should_judgeAReminderLate_only_whenItFiredMoreThanTenMinutesAfterItsTime() {
        // Given
        val due = NOON.toEpochMilliseconds()

        // When / Then
        assertFalse(reminderLate(due, due + 10.minutes.inWholeMilliseconds))
        assertTrue(reminderLate(due, due + 10.minutes.inWholeMilliseconds + 1))
        assertFalse(reminderLate(due, due - 1.minutes.inWholeMilliseconds))
    }

    @Test
    fun should_showTheHint_when_aXiaomiPhoneRanSyncLateAndWasNeverDismissed() =
        runTest {
            // Given
            val limits = limits("Xiaomi")
            limits.periodicSyncRan(NOON - 90.minutes)
            limits.appBackgrounded(NOON - 80.minutes)

            // When
            limits.appForegrounded(NOON)

            // Then
            assertTrue(shown(limits))
        }

    @Test
    fun should_notShowTheHint_when_syncRanOnTime() =
        runTest {
            // Given
            val limits = limits("Xiaomi")
            limits.periodicSyncRan(NOON - 20.minutes)
            limits.appBackgrounded(NOON - 80.minutes)

            // When
            limits.appForegrounded(NOON)

            // Then
            assertFalse(shown(limits))
        }

    @Test
    fun should_notShowTheHint_when_nobodyIsSignedIn() =
        runTest {
            // Given: sync is cancelled at sign-out, so a silent periodic worker proves nothing
            signedIn = false
            val limits = limits("Xiaomi")
            limits.appBackgrounded(NOON - 80.minutes)

            // When
            limits.appForegrounded(NOON)

            // Then
            assertFalse(shown(limits))
        }

    @Test
    fun should_showTheHint_when_aReminderFiredMoreThanTenMinutesLate() =
        runTest {
            // Given
            val limits = limits("POCO")
            limits.reminderArmed(NOON)

            // When
            limits.reminderFired(NOON + 11.minutes)

            // Then
            assertTrue(shown(limits))
        }

    @Test
    fun should_notShowTheHint_when_aReminderFiredOnTimeOrWasNeverArmed() =
        runTest {
            // Given
            val limits = limits("Redmi")

            // When
            limits.reminderFired(NOON + 180.minutes)
            limits.reminderArmed(NOON)
            limits.reminderFired(NOON + 10.minutes)

            // Then
            assertFalse(shown(limits))
        }

    @Test
    fun should_neverShowTheHint_when_theManufacturerIsNotXiaomiFamily() =
        runTest {
            // Given
            val limits = limits("samsung")
            limits.periodicSyncRan(NOON - 90.minutes)
            limits.appBackgrounded(NOON - 80.minutes)
            limits.reminderArmed(NOON - 80.minutes)

            // When
            limits.appForegrounded(NOON)
            limits.reminderFired(NOON)

            // Then
            assertFalse(shown(limits))
        }

    @Test
    fun should_hideTheHintForGood_when_itIsDismissed() =
        runTest {
            // Given
            val limits = limits("Xiaomi")
            limits.reminderArmed(NOON)
            limits.reminderFired(NOON + 30.minutes)
            assertTrue(shown(limits))

            // When
            limits.dismiss()
            limits.reminderArmed(NOON + 60.minutes)
            limits.reminderFired(NOON + 120.minutes)

            // Then
            assertFalse(shown(limits))
            assertEquals(true, prefs.backgroundHintDismissed.first())
        }
}
