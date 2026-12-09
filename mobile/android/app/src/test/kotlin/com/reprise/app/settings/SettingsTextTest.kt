package com.reprise.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class SettingsTextTest {
    private val today = LocalDate.parse("2026-11-13")

    private fun synced(
        at: String?,
        online: Boolean = true,
    ) = lastSyncedText(at, online, today, ZoneOffset.ofHours(3), Locale.UK)

    @Test
    fun should_countWaitingChangesInWords_when_anyNumberIsQueued() {
        // Given / When / Then
        assertEquals("No changes waiting", waitingText(0))
        assertEquals("1 change waiting", waitingText(1))
        assertEquals("2 changes waiting", waitingText(2))
    }

    @Test
    fun should_showOnlyTheTime_when_theLastPullWasToday() {
        // Given / When / Then: in the phone's own zone, not UTC
        assertEquals("Last synced 14:02", synced("2026-11-13T11:02:00Z"))
    }

    @Test
    fun should_showTheDate_when_theLastPullWasAnotherDay() {
        // Given / When / Then
        assertEquals("Last synced 12 Nov 2026, 14:02", synced("2026-11-12T11:02:00Z"))
    }

    @Test
    fun should_sayOfflineNow_when_theNetworkIsDown() {
        // Given / When / Then
        assertEquals("Last synced 14:02 · offline now", synced("2026-11-13T11:02:00Z", online = false))
        assertEquals("Never synced · offline now", synced(null, online = false))
    }

    @Test
    fun should_sayNever_when_nothingWasPulledYet() {
        // Given / When / Then
        assertEquals("Never synced", synced(null))
    }

    @Test
    fun should_useTheDisplayNameThenTheEmail_when_drawingTheInitial() {
        // Given / When / Then
        assertEquals("S", initialOf(" sam ", "x@example.com"))
        assertEquals("A", initialOf(null, "ana@example.com"))
        assertEquals("A", initialOf("  ", "ana@example.com"))
        assertEquals(null, initialOf(null, null))
    }
}
