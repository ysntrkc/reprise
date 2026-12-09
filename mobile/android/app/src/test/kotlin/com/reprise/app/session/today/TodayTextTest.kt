package com.reprise.app.session.today

import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SetType
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** The words on Today, the start sheet and the guard, from frames 01–03 and the PWA's `RoutinesPage`. */
class TodayTextTest {
    private val today = LocalDate.parse("2026-11-14")
    private val zone = ZoneOffset.ofHours(3)

    private fun set(
        completed: Boolean = false,
        weightKg: Double? = null,
        reps: Int? = null,
        repsLabel: String? = null,
        durationSeconds: Int? = null,
        setType: SetType = SetType.WORKING,
    ) = ExerciseSet(
        id = "s",
        setIndex = 0,
        setType = setType,
        reps = reps,
        repsLabel = repsLabel,
        weightKg = weightKg,
        perSide = false,
        durationSeconds = durationSeconds,
        completed = completed,
    )

    private fun exercise(
        sets: List<ExerciseSet>,
        kind: LoggingKind = LoggingKind.STRENGTH,
        bodyweight: Boolean = false,
        targetSets: Int? = null,
        targetReps: Int? = null,
        targetSetReps: List<String>? = null,
        targetDurationSeconds: Int? = null,
    ) = SessionExercise(
        id = "x",
        exerciseId = "e1",
        orderIndex = 0,
        kind = kind,
        bodyweight = bodyweight,
        targetSets = targetSets,
        targetReps = targetReps,
        targetSetReps = targetSetReps,
        targetDurationSeconds = targetDurationSeconds,
        sets = sets,
    )

    private fun session(
        startedAt: String? = "2026-11-14T15:05:00Z",
        performedOn: String = "2026-11-14",
        sets: Int = 7,
    ) = Session(
        performedOn = performedOn,
        status = SessionStatus.DRAFT,
        startedAt = startedAt,
        exercises = listOf(exercise(List(sets) { set(completed = true) })),
    )

    @Test
    fun should_countDaysInWords_when_aDayIsSetAgainstToday() {
        // Given / When / Then: the PWA's relativeDate, never negative
        assertEquals("today", relativeDay("2026-11-14", today))
        assertEquals("today", relativeDay("2026-11-15", today))
        assertEquals("yesterday", relativeDay("2026-11-13", today))
        assertEquals("3 days ago", relativeDay("2026-11-11", today))
    }

    @Test
    fun should_sayOfflineAndWhatWaits_when_theBarStatusIsBuilt() {
        // Given / When / Then: frame 01's "Offline · 1 change waiting"; nothing to say online and empty
        assertEquals("Offline · 1 change waiting", statusLine(online = false, waiting = 1))
        assertEquals("Offline", statusLine(online = false, waiting = 0))
        assertEquals("2 changes waiting", statusLine(online = true, waiting = 2))
        assertNull(statusLine(online = true, waiting = 0))
    }

    @Test
    fun should_useTheSingular_when_oneIsCounted() {
        // Given / When / Then
        assertEquals("1 exercise", counted(1, "exercise", "exercises"))
        assertEquals("6 exercises", counted(6, "exercise", "exercises"))
        assertEquals("0 sets", counted(0, "set", "sets"))
    }

    @Test
    fun should_showTheLocalStartTime_when_theSessionHasOne() {
        // Given / When / Then
        assertEquals("In progress · started 18:05", startedLine("2026-11-14T15:05:00Z", zone))
        assertEquals("In progress · started —", startedLine(null, zone))
    }

    @Test
    fun should_writeTheDayAsTheWebDoes_when_aDateIsShown() {
        // Given / When / Then: "Sun 9 Nov", the stored calendar date with no zone shift
        assertEquals("Sun 8 Nov", formatDay("2026-11-08"))
        assertEquals("Tue 6 Oct", formatDay("2026-10-06"))
    }

    @Test
    fun should_sayWhenTheOpenSessionStartedAndWhatItHolds_when_theGuardIsShown() {
        // Given / When / Then: frame 03's body
        assertEquals(
            "Started today at 18:05, with 7 sets logged. You can carry on with it, or start Pull A as well; " +
                "both stay in History.",
            guardBody(session(), "Pull A", today, zone),
        )
        assertEquals(
            "Started yesterday at 18:05, with 1 set logged. You can carry on with it, or start an empty session " +
                "as well; both stay in History.",
            guardBody(session("2026-11-13T15:05:00Z", "2026-11-13", sets = 1), null, today, zone),
        )
        assertEquals(
            "Started on Sun 8 Nov, with 0 sets logged. You can carry on with it, or start Legs as well; " +
                "both stay in History.",
            guardBody(session(null, "2026-11-08", sets = 0), "Legs", today, zone),
        )
    }

    @Test
    fun should_countOnlyLoggedWorkingSets_when_theGuardCountsSets() {
        // Given: a warm-up and an open set do not count, as sessionTotals rules
        val open =
            Session(
                performedOn = "2026-11-14",
                status = SessionStatus.DRAFT,
                startedAt = "2026-11-14T15:05:00Z",
                exercises =
                    listOf(
                        exercise(
                            listOf(
                                set(completed = true, setType = SetType.WARMUP),
                                set(completed = true),
                                set(completed = false),
                            ),
                        ),
                    ),
            )

        // When / Then
        assertEquals(
            "Started today at 18:05, with 1 set logged. You can carry on with it, or start Legs as well; " +
                "both stay in History.",
            guardBody(open, "Legs", today, zone),
        )
    }

    @Test
    fun should_describeTheTarget_when_aStrengthExerciseIsPreviewed() {
        // Given / When / Then: the routine's count by its reps, ranges with an en dash
        assertEquals("3 × 5", previewTarget(exercise(List(3) { set(reps = 5) }, targetSets = 3, targetReps = 5)))
        assertEquals("4 × 6–8", previewTarget(exercise(List(4) { set(repsLabel = "6-8") }, targetSets = 4)))
        // A routine's own pyramid, per set
        assertEquals(
            "12 / 10 / 8–10",
            previewTarget(exercise(List(3) { set() }, targetSets = 3, targetSetReps = listOf("12", "10", "8-10"))),
        )
        // No count from the routine: the sets composed
        assertEquals("2 × —", previewTarget(exercise(List(2) { set() })))
        // Bodyweight says so after the target
        assertEquals(
            "4 × 6–8 · bodyweight",
            previewTarget(exercise(List(4) { set(repsLabel = "6-8") }, targetSets = 4, bodyweight = true)),
        )
    }

    @Test
    fun should_describeTheTime_when_aHoldOrCardioIsPreviewed() {
        // Given / When / Then: frame 02's "2 × 0:45 hold"
        assertEquals(
            "2 × 0:45 hold",
            previewTarget(
                exercise(
                    List(2) { set(durationSeconds = 45) },
                    LoggingKind.HOLD,
                    targetSets = 2,
                    targetDurationSeconds = 45,
                ),
            ),
        )
        assertEquals(
            "1 × 20:00",
            previewTarget(exercise(listOf(set(durationSeconds = 1200)), LoggingKind.CARDIO)),
        )
        assertEquals("1 × —", previewTarget(exercise(listOf(set()), LoggingKind.CARDIO)))
    }

    @Test
    fun should_showTheFirstSetsLoad_when_aWeightIsPreviewed() {
        // Given / When / Then: signed for bodyweight, a dash for none
        assertEquals("145 kg", previewWeight(exercise(listOf(set(weightKg = 145.0))), WeightUnit.KG))
        assertEquals("+5 kg", previewWeight(exercise(listOf(set(weightKg = 5.0)), bodyweight = true), WeightUnit.KG))
        assertEquals("—", previewWeight(exercise(listOf(set())), WeightUnit.KG))
        assertEquals("—", previewWeight(exercise(emptyList()), WeightUnit.KG))
    }
}
