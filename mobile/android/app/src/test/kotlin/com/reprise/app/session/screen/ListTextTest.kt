package com.reprise.app.session.screen

import androidx.compose.ui.geometry.Rect
import com.reprise.app.ui.dropTarget
import com.reprise.app.ui.insertionAt
import com.reprise.core.session.LoggingKind
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** The List view's words (frames 14–16). Rules from the PWA's `ListView` and `ExercisePickerSheet`. */
class ListTextTest {
    private val kg = WeightUnit.KG

    @Test
    fun should_stateThePlan_when_nothingIsLogged() {
        // Given / When / Then: sets × reps · weight
        assertEquals(
            "3 × 12 · 20 kg planned",
            plannedLine(
                exercise(1, 0, listOf(set(2, weightKg = 20.0, reps = 10)), targetSets = 3, targetReps = 12),
                kg,
            ),
        )
        // No target: the sets there and the first set's reps
        assertEquals("2 × 8 planned", plannedLine(exercise(1, 0, listOf(set(2, reps = 8), set(3, 1))), kg))
        // Nothing at all
        assertEquals("— × — planned", plannedLine(exercise(1, 0, emptyList()), kg))
        // Timed work shows its time; a hold never shows a weight
        assertEquals(
            "3 × 1:00 planned",
            plannedLine(
                exercise(
                    1,
                    0,
                    listOf(set(2, weightKg = 10.0)),
                    kind = LoggingKind.HOLD,
                    targetSets = 3,
                    targetDurationSeconds = 60,
                ),
                kg,
            ),
        )
        assertEquals(
            "3 × — planned",
            plannedLine(exercise(1, 0, emptyList(), kind = LoggingKind.HOLD, targetSets = 3), kg),
        )
        // Cardio takes the first set's time when there is no target
        assertEquals(
            "1 × 10:00 planned",
            plannedLine(exercise(1, 0, listOf(set(2, durationSeconds = 600)), kind = LoggingKind.CARDIO), kg),
        )
        // Bodyweight work shows the added weight signed
        assertEquals(
            "3 × 8 · +10 kg planned",
            plannedLine(
                exercise(1, 0, listOf(set(2, weightKg = 10.0)), bodyweight = true, targetSets = 3, targetReps = 8),
                kg,
            ),
        )
        // In pounds
        assertEquals(
            "1 × 5 · 220.5 lb planned",
            plannedLine(exercise(1, 0, listOf(set(2, weightKg = 100.0, reps = 5))), WeightUnit.LB),
        )
    }

    @Test
    fun should_stateEachSetsReps_when_theRepsDifferPerSet() {
        // Given
        val e =
            exercise(1, 0, listOf(set(2, weightKg = 60.0), set(3, 1, weightKg = 70.0)), bodyweight = false)
                .copy(targetSetReps = listOf("8-10", "6"))

        // When / Then: the range of weights
        assertEquals("8–10 / 6 · 60–70 kg planned", plannedLine(e, kg))
        assertEquals(
            "8–10 / 6 · 60 kg planned",
            plannedLine(e.copy(sets = e.sets.map { it.copy(weightKg = 60.0) }), kg),
        )
        assertEquals("8–10 / 6 planned", plannedLine(e.copy(sets = e.sets.map { it.copy(weightKg = null) }), kg))
        // Bodyweight: each end signed when above zero
        assertEquals(
            "8–10 / 6 · 0–+10 kg planned",
            plannedLine(
                e.copy(bodyweight = true, sets = listOf(set(2, weightKg = 0.0), set(3, 1, weightKg = 10.0))),
                kg,
            ),
        )
    }

    @Test
    fun should_countTheLoggedSetsAndTheTop_when_someAreLogged() {
        // Given
        val e =
            exercise(
                1,
                0,
                listOf(
                    set(2, weightKg = 50.0, reps = 7, completed = true),
                    set(3, 1, weightKg = 55.0, reps = 6),
                    set(4, 2, weightKg = 52.5, reps = 6, completed = true),
                ),
            )

        // When / Then: only logged sets count towards the top
        assertEquals("2 of 3 sets · top 52.5 kg", progressLine(e, kg))
        // Frame 18: one set is "set"; a hold names its longest, cardio nothing
        assertEquals(
            "1 of 1 set",
            progressLine(exercise(1, 0, listOf(set(2, reps = 7, completed = true))), kg),
        )
        val holds =
            listOf(
                set(3, 0, durationSeconds = 55, completed = true),
                set(4, 1, durationSeconds = 60, completed = true),
                set(5, 2, durationSeconds = 90),
            )
        assertEquals("2 of 3 sets · best 1:00", progressLine(exercise(2, 0, holds, kind = LoggingKind.HOLD), kg))
        assertEquals(
            "1 of 1 set",
            progressLine(
                exercise(
                    3,
                    0,
                    listOf(set(6, weightKg = 5.0, durationSeconds = 600, completed = true)),
                    kind = LoggingKind.CARDIO,
                ),
                kg,
            ),
        )
    }

    @Test
    fun should_giveTheDayAndStart_when_theSessionHasStarted() {
        // Given / When / Then: the start in the phone's zone
        assertEquals(
            "Sat 14 Nov, 18:05",
            sessionDateLine("2026-11-14", "2026-11-14T15:05:00Z", ZoneId.of("Europe/Istanbul")),
        )
        assertEquals("Sat 14 Nov", sessionDateLine("2026-11-14", null, ZoneId.of("Europe/Istanbul")))
    }

    @Test
    fun should_sayWhatStays_when_anExerciseIsSwapped() {
        // Given
        val two = listOf(set(2, completed = true), set(3, 1, completed = true), set(4, 2), set(5, 3))

        // When / Then: frame 16
        assertEquals(
            "2 sets are logged. They stay under Bench press, and the 2 sets left move to the new exercise, without weights.",
            swapNote(exercise(1, 0, two), "Bench press"),
        )
        assertEquals(
            "1 set is logged. It stays under Bench press, and the 1 set left moves to the new exercise, without weights.",
            swapNote(exercise(1, 0, two.take(1) + two.last()), "Bench press"),
        )
        assertEquals(
            "2 sets are logged. They stay under Bench press, and the new exercise starts with no sets.",
            swapNote(exercise(1, 0, two.take(2)), "Bench press"),
        )
        // Nothing logged: the PWA's line
        assertEquals(
            "Unlogged sets keep their reps and duration; weights are cleared for the new exercise.",
            swapNote(exercise(1, 0, listOf(set(4))), "Bench press"),
        )
    }

    @Test
    fun should_dropBeforeTheFirstBlockBelowThePointer_when_dragged() {
        // Given: three blocks, 100 px tall, middles at 50, 150, 250
        val bounds = (0..2).associateWith { Rect(0f, it * 100f, 10f, it * 100f + 100f) }

        // When / Then
        assertEquals(0, insertionAt(-40f, 3, bounds))
        assertEquals(1, insertionAt(60f, 3, bounds))
        // Above a block's middle drops before it, though below its top
        assertEquals(1, insertionAt(120f, 3, bounds))
        assertEquals(3, insertionAt(260f, 3, bounds))
        // A block not yet measured is passed over
        assertEquals(2, insertionAt(60f, 3, bounds - 1 - 0))
    }

    @Test
    fun should_landOneUp_when_droppedBelowItself() {
        // Given / When / Then: the PWA's `usePointerReorder`
        assertEquals(0, dropTarget(2, 0))
        assertEquals(2, dropTarget(0, 3))
        assertEquals(1, dropTarget(1, 2))
        assertEquals(1, dropTarget(1, 1))
    }
}
