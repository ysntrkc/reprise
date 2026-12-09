package com.reprise.app.session.screen

import com.reprise.core.exercise.LastSet
import com.reprise.core.exercise.LastTime
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RestDefaults
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Focus screen's words. Rules from the PWA's `FocusExercise`, `SetLedger`, `FocusView` and `SessionPage`. */
class SessionTextTest {
    private val defaults = RestDefaults(120, 180)

    @Test
    fun should_stateTheTargetAndRest_when_theExerciseHasOne() {
        // Given / When / Then: the PWA's prescription line
        assertEquals(
            "4 × 5 · rest 2:00",
            prescriptionLine(exercise(1, 0, listOf(set(2)), targetSets = 4, targetReps = 5), defaults),
        )
        // The set's own rest wins over the default; a superset rests after the pair
        assertEquals(
            "3 × 12 · rest 1:30 after the pair",
            prescriptionLine(
                exercise(
                    1,
                    0,
                    listOf(set(2, restSeconds = 90)),
                    targetSets = 3,
                    targetReps = 12,
                    supersetGroup = uuid(9),
                ),
                defaults,
            ),
        )
        // The exercise's own rest wins over the set's
        assertEquals(
            "3 × 12 · rest 0:45",
            prescriptionLine(
                exercise(
                    1,
                    0,
                    listOf(set(2, restSeconds = 90)),
                    targetSets = 3,
                    targetReps = 12,
                    targetRestSeconds = 45,
                ),
                defaults,
            ),
        )
        // Timed work shows its time; rest Off leaves the rest out
        assertEquals(
            "3 × 1:00",
            prescriptionLine(
                exercise(1, 0, listOf(set(2)), kind = LoggingKind.HOLD, targetSets = 3, targetDurationSeconds = 60),
                RestDefaults(null, null),
            ),
        )
        // Unknown sets show a dash
        assertEquals("— × 8 · rest 2:00", prescriptionLine(exercise(1, 0, listOf(set(2)), targetReps = 8), defaults))
    }

    @Test
    fun should_takeThePendingSetsRest_when_theExerciseStatesNone() {
        // Given: the logged set rested 1:30, the next one is set for 2:00
        val e =
            exercise(
                1,
                0,
                listOf(set(2, restSeconds = 90, completed = true), set(3, 1, restSeconds = 120)),
                targetSets = 2,
                targetReps = 5,
            )

        // When / Then
        assertEquals("2 × 5 · rest 2:00", prescriptionLine(e, defaults))
    }

    @Test
    fun should_stateNothing_when_theExerciseHasNoTarget() {
        // Given / When / Then
        assertNull(prescriptionLine(exercise(1, 0, listOf(set(2))), defaults))
        // A cardio piece without a duration target is not timed
        assertNull(prescriptionLine(exercise(1, 0, listOf(set(2)), kind = LoggingKind.CARDIO), defaults))
    }

    @Test
    fun should_summariseASet_when_itIsNotTheLiveOne() {
        // Given / When / Then: the PWA's ledger summary
        assertEquals("82.5 kg · 5 reps", ledgerSummary(set(1, weightKg = 82.5, reps = 5), WeightUnit.KG))
        assertEquals(
            "600 s · 2.4 km · 22 RPM",
            ledgerSummary(set(1, durationSeconds = 600, distanceKm = 2.4, rpm = 22), WeightUnit.KG),
        )
        assertEquals("—", ledgerSummary(set(1), WeightUnit.KG))
        assertEquals("181.9 lb · 5 reps", ledgerSummary(set(1, weightKg = 82.5, reps = 5), WeightUnit.LB))
    }

    @Test
    fun should_listLastTimesSetsCompactly_when_thereAreSome() {
        // Given
        val last =
            LastTime(
                "2026-11-11",
                null,
                List(2) { LastSet(set(it, weightKg = 80.0, reps = 5, completed = true), LoggingKind.STRENGTH) },
            )

        // When / Then
        assertEquals("Last time · 11 Nov: 80×5 · 80×5", lastTimeLine(last, WeightUnit.KG))
        assertNull(lastTimeLine(last.copy(sets = emptyList()), WeightUnit.KG))
        assertNull(lastTimeLine(null, WeightUnit.KG))
    }

    @Test
    fun should_placeTheMemberInItsSuperset_when_grouped() {
        // Given / When / Then
        assertEquals("Superset · 1 of 2 · rest after Triceps pushdown", supersetLine(0, 2, "Triceps pushdown"))
    }

    @Test
    fun should_countTheWorkoutClock_when_theSessionHasStarted() {
        // Given / When / Then: m:ss, h:mm:ss from an hour, never negative
        val start = "2026-11-14T15:00:00Z"
        assertEquals("38:12", workoutClock(start, millis("2026-11-14T15:38:12Z")))
        assertEquals("1:04:27", workoutClock(start, millis("2026-11-14T16:04:27Z")))
        assertEquals("0:00", workoutClock(start, millis("2026-11-14T14:59:00Z")))
        assertNull(workoutClock(null, 0))
    }

    @Test
    fun should_readTypedNumbers_when_aFieldIsEdited() {
        // Given / When / Then: whole numbers for counts, a comma or a point for decimals, mm:ss for time
        assertEquals(5, wholeOf("5"))
        assertNull(wholeOf(""))
        assertNull(wholeOf("5.5"))
        assertEquals(2.5, decimalOf("2,5"))
        assertEquals(2.4, decimalOf("2.4"))
        assertNull(decimalOf("x"))
        assertNull(decimalOf(" "))
        assertEquals(600, secondsOf("10:00"))
        assertEquals(45, secondsOf("45"))
        assertNull(secondsOf("1:75"))
        assertEquals(119, secondsOf("1:59"))
        assertNull(secondsOf("1:60"))
        assertNull(secondsOf("a:00"))
    }

    private fun millis(stamp: String) =
        java.time.Instant
            .parse(stamp)
            .toEpochMilli()
}
