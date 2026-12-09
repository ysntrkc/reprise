package com.reprise.app.session.screen

import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RecordBest
import com.reprise.core.session.RecordSummary
import com.reprise.core.session.RecordType
import com.reprise.core.session.SetType
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** Frames 18–19's words. */
class FinishTextTest {
    private val utc = ZoneId.of("UTC")
    private val now = Instant.parse("2026-11-14T20:00:00Z")

    @Test
    fun should_nameTheRecordAndWhatItBeat_when_aSetIsARecord() {
        // Given
        val distance = RecordBest(RecordType.MAX_DISTANCE, 2.4, 2.1)
        val estimate = RecordBest(RecordType.EST_1RM, 96.25, 92.0)
        val weight = RecordBest(RecordType.MAX_WEIGHT, 82.5, 80.0)

        // When / Then: frame 18's line, and the PWA's spoken sentence
        assertEquals(
            "New record · Rowing machine, distance 2.4 km",
            recordStatus("Rowing machine", distance, WeightUnit.KG),
        )
        assertEquals(
            "New record. Rowing machine, distance 2.4 km, up from 2.1.",
            recordSpoken("Rowing machine", distance, WeightUnit.KG),
        )
        assertEquals(
            "New record. Bench press, estimated one-rep max 96 kilograms, up from 92.",
            recordSpoken("Bench press", estimate, WeightUnit.KG),
        )
        assertEquals(
            "New record · Bench press, top weight 181.9 lb",
            recordStatus("Bench press", weight, WeightUnit.LB),
        )
        assertEquals(
            "New record. Bench press, top weight 181.9 pounds, up from 176.4.",
            recordSpoken("Bench press", weight, WeightUnit.LB),
        )
    }

    @Test
    fun should_labelEveryRecordType_when_named() {
        // Given / When / Then
        assertEquals(
            listOf("e1RM", "top weight", "volume", "longest", "distance", "reps"),
            listOf(
                RecordType.EST_1RM,
                RecordType.MAX_WEIGHT,
                RecordType.MAX_VOLUME,
                RecordType.MAX_DURATION,
                RecordType.MAX_DISTANCE,
                RecordType.MAX_REPS,
            ).map(::recordLabel),
        )
    }

    @Test
    fun should_nameTheSummaryRecordAndTheOthers_when_listed() {
        // Given
        val alone = RecordSummary(RecordType.MAX_DISTANCE, 2.4, 2.1, uuid(1), emptyList())
        val more =
            RecordSummary(RecordType.EST_1RM, 96.25, 92.0, uuid(2), listOf(RecordType.MAX_WEIGHT, RecordType.MAX_REPS))

        // When / Then
        assertEquals("Rowing machine · distance 2.4 km", summaryRecordLine("Rowing machine", alone, WeightUnit.KG))
        assertEquals(
            "Bench press · e1RM 96 kg · also top weight, reps",
            summaryRecordLine("Bench press", more, WeightUnit.KG),
        )
    }

    @Test
    fun should_sayWhenItWasCompleted_when_shown() {
        // Given / When / Then
        assertEquals("Completed today at 19:10", completedLine("2026-11-14T19:10:00Z", now, utc))
        assertEquals("Completed yesterday at 07:05", completedLine("2026-11-13T07:05:00Z", now, utc))
        assertEquals("Completed Wed 11 Nov at 18:00", completedLine("2026-11-11T18:00:00Z", now, utc))
        assertEquals("Completed", completedLine(null, now, utc))
        // The day is the device's, not UTC's: at 22:45 UTC it is already the 15th in Istanbul
        assertEquals(
            "Completed today at 01:30",
            completedLine("2026-11-14T22:30:00Z", Instant.parse("2026-11-14T22:45:00Z"), ZoneId.of("Europe/Istanbul")),
        )
    }

    @Test
    fun should_foldEqualSets_when_summarised() {
        // Given
        val same = exercise(1, 0, List(4) { set(10 + it, it, weightKg = 82.5, reps = 5, completed = true) })
        val reps =
            exercise(
                2,
                1,
                listOf(7, 6, 6).mapIndexed { i, r -> set(20 + i, i, weightKg = 50.0, reps = r, completed = true) },
            )
        val mixed =
            exercise(
                3,
                2,
                listOf(
                    set(30, 0, weightKg = 60.0, reps = 8, completed = true),
                    set(31, 1, weightKg = 65.0, reps = 6, completed = true),
                ),
            )

        // When / Then: frame 19's lines
        assertEquals("4 × 82.5 kg × 5", exerciseShorthand(same, WeightUnit.KG))
        assertEquals("50 kg × 7 · 6 · 6", exerciseShorthand(reps, WeightUnit.KG))
        assertEquals("60 kg × 8 · 65 kg × 6", exerciseShorthand(mixed, WeightUnit.KG))
    }

    @Test
    fun should_countOnlyLoggedWorkingSets_when_summarised() {
        // Given: a warm-up and an unlogged set around one working set
        val e =
            exercise(
                1,
                0,
                listOf(
                    set(10, 0, weightKg = 40.0, reps = 10, completed = true, setType = SetType.WARMUP),
                    set(11, 1, weightKg = 80.0, reps = 5, completed = true),
                    set(12, 2, weightKg = 80.0, reps = 5),
                ),
            )

        // When / Then
        assertEquals("80 kg × 5", exerciseShorthand(e, WeightUnit.KG))
        assertEquals("No sets logged", exerciseShorthand(exercise(2, 1, listOf(set(20))), WeightUnit.KG))
    }

    @Test
    fun should_writeRepsTimesAndDistances_when_theSetsCarryThem() {
        // Given
        val bodyweight =
            exercise(1, 0, List(3) { set(10 + it, it, reps = 12, completed = true) }, bodyweight = true)
        val weighted =
            exercise(2, 1, List(2) { set(20 + it, it, weightKg = 10.0, reps = 8, completed = true) }, bodyweight = true)
        val holds =
            exercise(
                3,
                2,
                listOf(
                    set(30, 0, durationSeconds = 60, completed = true),
                    set(31, 1, durationSeconds = 45, completed = true),
                ),
                kind = LoggingKind.HOLD,
            )
        val row =
            exercise(
                4,
                3,
                listOf(set(40, 0, durationSeconds = 600, distanceKm = 2.4, completed = true)),
                kind = LoggingKind.CARDIO,
            )
        val weightOnly = exercise(5, 4, listOf(set(50, 0, weightKg = 20.0, completed = true)))

        // When / Then
        assertEquals("3 × 12 reps", exerciseShorthand(bodyweight, WeightUnit.KG))
        assertEquals("2 × +10 kg × 8", exerciseShorthand(weighted, WeightUnit.KG))
        assertEquals("1:00 · 0:45", exerciseShorthand(holds, WeightUnit.KG))
        assertEquals("10:00 2.4 km", exerciseShorthand(row, WeightUnit.KG))
        assertEquals("20 kg", exerciseShorthand(weightOnly, WeightUnit.KG))
        // A set short of its reps keeps its weight; a hold with no time logged shows a dash
        val short =
            exercise(
                6,
                5,
                listOf(
                    set(60, 0, weightKg = 50.0, reps = 7, completed = true),
                    set(61, 1, weightKg = 50.0, completed = true),
                ),
            )
        assertEquals("50 kg × 7 · 50 kg", exerciseShorthand(short, WeightUnit.KG))
        assertEquals(
            "—",
            exerciseShorthand(
                exercise(7, 6, listOf(set(70, 0, completed = true)), kind = LoggingKind.HOLD),
                WeightUnit.KG,
            ),
        )
        // A hold that kept a weight and reps from before its kind changed still reads as times
        val strayed =
            exercise(
                8,
                7,
                listOf(
                    set(80, 0, weightKg = 20.0, reps = 5, durationSeconds = 60, completed = true),
                    set(81, 1, weightKg = 20.0, reps = 5, durationSeconds = 45, completed = true),
                ),
                kind = LoggingKind.HOLD,
            )
        assertEquals("1:00 · 0:45", exerciseShorthand(strayed, WeightUnit.KG))
    }
}
