package com.reprise.app.settings

import com.reprise.app.data.db.PrefEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.inMemoryDb
import com.reprise.core.session.HoldTimer
import com.reprise.core.session.RestDefaults
import com.reprise.core.session.RestTimer
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PreferencesTest {
    private lateinit var db: RepriseDatabase
    private lateinit var prefs: Preferences

    @Before
    fun setUp() {
        db = inMemoryDb()
        prefs = Preferences(db.prefs())
    }

    @After
    fun tearDown() = db.close()

    private suspend fun stored(
        key: String,
        value: String,
    ) = db.prefs().put(PrefEntity(key, value))

    @Test
    fun should_giveThePwaDefaults_when_nothingIsStored() =
        runTest {
            // Given / When / Then
            assertEquals(false, prefs.effort.first())
            assertEquals(RestDefaults(120, 180), prefs.restDefaults.first())
            assertEquals(true, prefs.restAlert.first())
            assertEquals(WeightUnit.KG, prefs.unit.first())
            assertNull(prefs.restTimer.first())
            assertNull(prefs.holdTimer.first())
            assertEquals(emptyList<Double>(), prefs.missingToday("s1").first())
        }

    @Test
    fun should_readBackWhatWasSet_when_eachPreferenceChanges() =
        runTest {
            // Given / When
            prefs.setEffort(true)
            prefs.setRestDefaults(RestDefaults(null, 90))
            prefs.setRestAlert(false)
            prefs.setUnit(WeightUnit.LB)
            prefs.setRestTimer(RestTimer("s1", endsAt = 5_000, remainingMs = null, totalMs = 90_000))
            prefs.setHoldTimer(HoldTimer("set-1", 1_000))

            // Then
            assertEquals(true, prefs.effort.first())
            assertEquals(RestDefaults(null, 90), prefs.restDefaults.first())
            assertEquals(false, prefs.restAlert.first())
            assertEquals(WeightUnit.LB, prefs.unit.first())
            assertEquals(RestTimer("s1", 5_000, null, 90_000), prefs.restTimer.first())
            assertEquals(HoldTimer("set-1", 1_000), prefs.holdTimer.first())

            // And switching effort back off reads off
            prefs.setEffort(false)
            assertEquals(false, prefs.effort.first())

            // And clearing a timer removes it
            prefs.setRestTimer(null)
            prefs.setHoldTimer(null)
            assertNull(prefs.restTimer.first())
            assertNull(prefs.holdTimer.first())
        }

    @Test
    fun should_fallBackPerKind_when_aStoredRestIsOffTheQuarterMinuteGrid() =
        runTest {
            // Given / When / Then: 30–300 s in 15 s steps, else the default; "off" is Off
            for ((raw, expected) in listOf(
                "45" to 45,
                "40" to 120,
                "15" to 120,
                "315" to 120,
                "300" to 300,
                "30" to 30,
                "x" to 120,
                "off" to null,
            )) {
                stored("rest.betweenSets", raw)
                assertEquals(raw, expected, prefs.restDefaults.first().betweenSets)
            }
        }

    @Test
    fun should_readNoTimer_when_theStoredOneIsMalformed() =
        runTest {
            // Given / When / Then: both or neither of endsAt and remainingMs, a negative span, not JSON
            for (raw in listOf(
                """{"endsAt":1,"remainingMs":2,"totalMs":3}""",
                """{"endsAt":null,"remainingMs":null,"totalMs":3}""",
                """{"endsAt":null,"remainingMs":-1,"totalMs":3}""",
                """{"endsAt":1,"remainingMs":null,"totalMs":-3}""",
                "nope",
            )) {
                stored("restTimer", raw)
                assertNull(raw, prefs.restTimer.first())
            }
            for (raw in listOf("""{"setId":"","startedAt":1}""", """{"setId":"a","startedAt":-1}""", "[]")) {
                stored("holdTimer", raw)
                assertNull(raw, prefs.holdTimer.first())
            }
            // A paused timer and one with no session (the PWA's legacy shape) both read
            stored("restTimer", """{"endsAt":null,"remainingMs":2,"totalMs":3}""")
            assertEquals(RestTimer(null, null, 2, 3), prefs.restTimer.first())
        }

    @Test
    fun should_keepEachSessionsCorrectionsApart_when_weightsAreMissingToday() =
        runTest {
            // Given
            prefs.addMissingToday("s1", 20.0)
            prefs.addMissingToday("s1", 20.0)
            prefs.addMissingToday("s1", 22.5)
            prefs.addMissingToday("s2", 10.0)

            // When
            prefs.restoreToday("s1", 20.0)

            // Then
            assertEquals(listOf(22.5), prefs.missingToday("s1").first())
            assertEquals(listOf(10.0), prefs.missingToday("s2").first())
            stored("missingToday.s3", """[5, "x", "7", 7.5]""")
            assertEquals(listOf(5.0, 7.5), prefs.missingToday("s3").first())
        }

    @Test
    fun should_forgetEverything_when_theAccountSignsOut() =
        runTest {
            // Given
            prefs.setEffort(true)
            prefs.setUnit(WeightUnit.LB)
            prefs.addMissingToday("s1", 20.0)

            // When: sign-out wipes every table
            db.clearAllTables()

            // Then
            assertEquals(false, prefs.effort.first())
            assertEquals(WeightUnit.KG, prefs.unit.first())
            assertEquals(emptyList<Double>(), prefs.missingToday("s1").first())
        }
}
