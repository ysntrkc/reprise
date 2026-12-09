package com.reprise.core.routine

import kotlin.test.Test
import kotlin.test.assertEquals

class BlockReorderTest {
    private fun entry(
        id: String,
        group: String? = null,
    ) = RoutineEntry(id = id, orderIndex = 0, supersetGroup = group)

    private fun List<RoutineEntry>.shape() = map { it.id to it.supersetGroup }

    @Test
    fun should_moveTheWholeSuperset_when_reorderingByBlock() {
        // Given a single entry, then a pair
        val entries = listOf(entry("a"), entry("b", "g"), entry("c", "g"))

        // When the pair (block 1) moves to the top
        val moved = reorderExercises(entries, from = 1, to = 0, byBlock = true)

        // Then both members move together and keep their key
        assertEquals(listOf("b" to "g", "c" to "g", "a" to null), moved.shape())
        assertEquals(listOf(0, 1, 2), moved.map { it.orderIndex })
    }

    @Test
    fun should_keepSeparatedRunsApart_when_aReusedKeyIsMovedNextToItsTwin() {
        // Given one key used by two separated pairs
        val entries = listOf(entry("a", "g"), entry("b", "g"), entry("x"), entry("c", "g"), entry("d", "g"))

        // When the single entry between them moves to the end
        val moved = reorderExercises(entries, from = 1, to = 2, byBlock = true)

        // Then the pairs stay two pairs, each under its own key
        assertEquals(listOf("a", "b", "c", "d", "x"), moved.map { it.id })
        assertEquals(
            2,
            moved
                .take(4)
                .mapNotNull { it.supersetGroup }
                .distinct()
                .size,
        )
        assertEquals(moved[0].supersetGroup, moved[1].supersetGroup)
        assertEquals(moved[2].supersetGroup, moved[3].supersetGroup)
    }
}
