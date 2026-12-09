package com.reprise.app.session.screen

import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frame 16's lists. Rules from the PWA's `ExercisePickerSheet`; names sort through Android's ICU. */
@RunWith(RobolectricTestRunner::class)
class PickerListsTest {
    private fun lift(
        id: String,
        name: String,
        equipment: String,
        vararg primary: String,
    ) = CatalogueExercise(id = id, name = name, equipment = equipment, primaryMuscles = primary.toList(), version = 1)

    private val bench = lift("bench", "Bench press", "barbell", "chest")
    private val dumbbell = lift("db", "Dumbbell bench press", "dumbbell", "chest")
    private val machine = lift("machine", "Chest press machine", "machine", "chest")
    private val pushUp = lift("push", "Push-up", "body only", "chest")
    private val arnold = lift("arnold", "Arnold press", "dumbbell", "shoulders")
    private val wheel = lift("wheel", "Ab wheel rollout", "other", "abdominals")
    private val catalogue = listOf(bench, dumbbell, machine, pushUp, arnold, wheel)
    private val none = ExerciseUsage(emptyList(), emptyMap(), emptyMap())
    private val benchEntry = exercise(1, 0, listOf(set(2)), exerciseId = "bench")

    private fun names(list: List<CatalogueExercise>) = list.map { it.name }

    @Test
    fun should_suggestTheSameMusclesAndListOnlyThem_when_swappingWithNoSearch() {
        // Given / When
        val lists = pickerLists(catalogue, none, "", null, swapping = benchEntry)

        // Then: suggestions first, then the rest of the same first muscle, never the exercise itself
        assertFalse(lists.prompt)
        assertEquals(listOf("Chest press machine", "Dumbbell bench press", "Push-up"), names(lists.suggestions))
        assertEquals(emptyList<String>(), names(lists.all))
        assertNull(lists.byName)
    }

    @Test
    fun should_searchEverything_when_swappingWithAQueryOrEquipment() {
        // Given / When
        val typed = pickerLists(catalogue, none, "press", null, swapping = benchEntry)
        val dumbbells = pickerLists(catalogue, none, "", "dumbbell", swapping = benchEntry)

        // Then: no suggestions, every match but the exercise itself
        assertEquals(emptyList<String>(), names(typed.suggestions))
        assertEquals(listOf("Arnold press", "Chest press machine", "Dumbbell bench press"), names(typed.all))
        assertEquals("press", typed.byName)
        assertEquals(listOf("Arnold press", "Dumbbell bench press"), names(dumbbells.all))
    }

    @Test
    fun should_listEverything_when_swappingACustomName() {
        // Given: a custom name has no muscles to match
        val custom = exercise(1, 0, listOf(set(2)), customName = "Odd lift")

        // When
        val lists = pickerLists(catalogue, none, "", null, swapping = custom)

        // Then
        assertEquals(emptyList<String>(), names(lists.suggestions))
        assertEquals(6, lists.all.size)
    }

    @Test
    fun should_promptWithRecent_when_addingWithNoSearch() {
        // Given: logged before, newest first
        val usage =
            ExerciseUsage(
                listOf("arnold", "gone", "bench"),
                mapOf("arnold" to "2026-11-11"),
                mapOf("arnold" to 3),
            )

        // When
        val lists = pickerLists(catalogue, usage, "  ", null, swapping = null)

        // Then: a deleted exercise drops out of Recent
        assertTrue(lists.prompt)
        assertEquals(listOf("Arnold press", "Bench press"), names(lists.recent))
        assertNull(lists.byName)
    }

    @Test
    fun should_rankLoggedMatchesFirst_when_typing() {
        // Given
        val usage = ExerciseUsage(listOf("db"), emptyMap(), mapOf("db" to 4))

        // When
        val lists = pickerLists(catalogue, usage, "press", null, swapping = null)

        // Then
        assertFalse(lists.prompt)
        assertEquals("Dumbbell bench press", lists.all.first().name)
        assertEquals("press", lists.byName)
    }

    @Test
    fun should_capAtFifty_when_browsingALongList() {
        // Given: 60 barbell lifts
        val many = List(60) { lift("b$it", "Lift ${it.toString().padStart(2, '0')}", "barbell", "chest") }

        // When
        val browsing = pickerLists(many, none, "", "barbell", swapping = null)
        val typed = pickerLists(many, none, "lift", "barbell", swapping = null)

        // Then: only a blank search is capped
        assertEquals(50, browsing.all.size)
        assertEquals(60, browsing.total)
        assertEquals(60, typed.all.size)
        assertNull(typed.total)
    }

    @Test
    fun should_leaveRoomForSuggestions_when_theSwapListIsCapped() {
        // Given: 60 chest lifts on cable, one on another equipment
        val many =
            List(60) { lift("c$it", "Cable ${it.toString().padStart(2, '0')}", "cable", "chest") } + bench + dumbbell

        // When
        val lists = pickerLists(many, none, "", null, swapping = benchEntry)

        // Then: suggestions and the list share the fifty
        assertEquals(3, lists.suggestions.size)
        assertEquals(47, lists.all.size)
        assertEquals(61, lists.total)
    }

    @Test
    fun should_offerByNameOnlyUpTo160Characters_when_typing() {
        // Given / When / Then
        assertEquals("x".repeat(160), pickerLists(catalogue, none, " ${"x".repeat(160)} ", null, null).byName)
        assertNull(pickerLists(catalogue, none, "x".repeat(161), null, null).byName)
    }
}
