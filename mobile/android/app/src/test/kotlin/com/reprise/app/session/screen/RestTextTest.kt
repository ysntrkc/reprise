package com.reprise.app.session.screen

import com.reprise.core.session.RestTimer
import org.junit.Assert.assertEquals
import org.junit.Test

class RestTextTest {
    @Test
    fun should_sayTheTimeInWords_when_readAloud() {
        // Given / When / Then
        assertEquals("1 minute 47 seconds", spokenDuration(107))
        assertEquals("2 minutes", spokenDuration(120))
        assertEquals("45 seconds", spokenDuration(45))
        assertEquals("1 second", spokenDuration(1))
        assertEquals("0 seconds", spokenDuration(0))
        assertEquals("1 minute 1 second", spokenDuration(61))
    }

    @Test
    fun should_roundUp_when_partOfASecondIsLeft() {
        // Given
        val timer = RestTimer("s", endsAt = 10_001, remainingMs = null, totalMs = 60_000)

        // When / Then
        assertEquals(1, restLeft(timer, 10_000))
        assertEquals(0, restLeft(timer, 10_001))
        assertEquals(0, restLeft(timer, 20_000))
    }
}
