package com.reprise.core.equipment

import com.reprise.core.units.WeightUnit
import kotlin.test.Test
import kotlin.test.assertEquals

/** The rack editor's "Can reach": every weight in the entry's own unit, as `RackEditor` lists it. */
class ReachTest {
    @Test
    fun should_listTheWeightsInTheEntrysUnit_when_itIsCounted() {
        // Given: a 20 kg bar with one 25 kg plate a side, and a 45 lb bar with one 45 lb plate a side
        val kg =
            LegacyRackEntry(
                "BARBELL",
                RackMode.COUNT,
                base = 20.0,
                implementCount = 1,
                plates = listOf(RackPlate(25.0, 2)),
            )
        val lb =
            NativeRackEntry(
                "BARBELL",
                RackMode.COUNT,
                WeightUnit.LB,
                base = 45.0,
                implementCount = 1,
                plates = listOf(RackPlate(45.0, 2)),
            )

        // When / Then
        assertEquals(listOf(20.0, 70.0), reachIn(kg, 200.0))
        assertEquals(listOf(45.0, 135.0), reachIn(lb, 200.0))
    }

    @Test
    fun should_stopAtTheCeiling_when_theRackIsFull() {
        // Given
        val full = LegacyRackEntry("BARBELL", RackMode.PLENTIFUL, base = 20.0, implementCount = 1, step = 50.0)

        // When / Then: an entry with no jump yet reaches nothing
        assertEquals(listOf(20.0, 70.0, 120.0, 170.0), reachIn(full, 200.0))
        assertEquals(emptyList(), reachIn(full.copy(step = null), 200.0))
    }
}
