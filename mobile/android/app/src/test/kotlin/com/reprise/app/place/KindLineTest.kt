package com.reprise.app.place

import com.reprise.core.equipment.KindSummary
import com.reprise.core.units.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Test

/** A learned kind's line on frame 23. */
class KindLineTest {
    @Test
    fun should_nameWhatWasSeen_when_summarised() {
        // Given / When / Then
        assertEquals("No barbell seen", kindLine(KindSummary("barbell", null, null, seen = false), WeightUnit.KG))
        assertEquals(
            "10 kg Dumbbells",
            kindLine(KindSummary("dumbbell", null, 10.0 to 10.0, seen = true), WeightUnit.KG),
        )
        assertEquals(
            "Dumbbells 4–24 kg in 2 kg jumps",
            kindLine(KindSummary("dumbbell", 2.0, 4.0 to 24.0, seen = true), WeightUnit.KG),
        )
        assertEquals(
            "Dumbbells 8.8–52.9 lb in 4.4 lb jumps",
            kindLine(KindSummary("dumbbell", 2.0, 4.0 to 24.0, seen = true), WeightUnit.LB),
        )
    }
}
