package com.reprise.app.conflict

import com.reprise.app.session.screen.exercise
import com.reprise.app.session.screen.session
import com.reprise.app.session.screen.set
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SessionExercise
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Frame 07's per-set line: the first set the two copies disagree on, each copy's own value. */
class SetDiffTest {
    private val name = { e: SessionExercise -> e.customName ?: "Exercise" }

    private fun bench(
        vararg weights: Double,
        completed: Boolean = true,
    ) = exercise(
        1,
        0,
        weights.mapIndexed { i, w -> set(10 + i, i, weightKg = w, reps = 6, completed = completed) },
        customName = "Bench press",
    )

    @Test
    fun should_nameTheFirstSetThatDiffers_when_aWeightChanged() {
        // Given: set 3 at 82.5 here, 80 on the server
        val mine = session(bench(80.0, 80.0, 82.5, 82.5))
        val theirs = session(bench(80.0, 80.0, 80.0, 80.0))

        // When / Then
        assertEquals(
            SetDiff("Bench press, set 3", "82.5 kg × 6", "80 kg × 6"),
            firstDifferingSet(mine, theirs, name, WeightUnit.KG),
        )
        assertEquals(
            SetDiff("Bench press, set 3", "181.9 lb × 6", "176.4 lb × 6"),
            firstDifferingSet(mine, theirs, name, WeightUnit.LB),
        )
    }

    @Test
    fun should_findNothing_when_theSetsAgree() {
        // Given: other fields may differ; the sets do not
        val mine = session(bench(80.0, 82.5))
        val theirs = session(bench(80.0, 82.5), placeId = "elsewhere")

        // When / Then
        assertNull(firstDifferingSet(mine, theirs, name, WeightUnit.KG))
    }

    @Test
    fun should_dashTheMissingSide_when_aSetIsOnlyInOneCopy() {
        // Given
        val two = session(bench(80.0, 80.0))
        val three = session(bench(80.0, 80.0, 80.0))

        // When / Then
        assertEquals(
            SetDiff("Bench press, set 3", "80 kg × 6", "—"),
            firstDifferingSet(three, two, name, WeightUnit.KG),
        )
        assertEquals(
            SetDiff("Bench press, set 3", "—", "80 kg × 6"),
            firstDifferingSet(two, three, name, WeightUnit.KG),
        )
    }

    @Test
    fun should_sayWhichIsNotLogged_when_onlyTheTickDiffers() {
        // Given
        val logged = session(bench(80.0))
        val planned = session(bench(80.0, completed = false))

        // When / Then
        assertEquals(
            SetDiff("Bench press, set 1", "80 kg × 6", "80 kg × 6 · not logged"),
            firstDifferingSet(logged, planned, name, WeightUnit.KG),
        )
    }

    @Test
    fun should_orderByExercise_when_severalSetsDiffer() {
        // Given: the plank, second in order, is stored first; both its set and the bench's differ
        val plank = { seconds: Int ->
            exercise(
                2,
                1,
                listOf(set(20, 0, durationSeconds = seconds, completed = true)),
                customName = "Plank",
                kind = LoggingKind.HOLD,
            )
        }
        val mine = session(plank(60), bench(80.0))
        val theirs = session(plank(45), bench(85.0))

        // When / Then
        assertEquals(
            SetDiff("Bench press, set 1", "80 kg × 6", "85 kg × 6"),
            firstDifferingSet(mine, theirs, name, WeightUnit.KG),
        )
        assertEquals(
            SetDiff("Plank, set 1", "1:00", "0:45"),
            firstDifferingSet(session(plank(60)), session(plank(45)), name, WeightUnit.KG),
        )
    }

    @Test
    fun should_countSetsInTheirOrder_when_storedOutOfIt() {
        // Given: set 2 is stored before set 1
        val sets = { second: Double ->
            exercise(
                1,
                0,
                listOf(
                    set(11, 1, weightKg = second, reps = 6, completed = true),
                    set(10, 0, weightKg = 80.0, reps = 6, completed = true),
                ),
                customName = "Bench press",
            )
        }

        // When / Then
        assertEquals(
            SetDiff("Bench press, set 2", "82.5 kg × 6", "80 kg × 6"),
            firstDifferingSet(session(sets(82.5)), session(sets(80.0)), name, WeightUnit.KG),
        )
    }
}
