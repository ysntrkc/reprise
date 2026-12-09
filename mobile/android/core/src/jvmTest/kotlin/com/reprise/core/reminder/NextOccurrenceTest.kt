package com.reprise.core.reminder

import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/*
 * The phone's alarm must fire when the server's `ReminderSchedule` does: ISO days (1 = Monday to
 * 7 = Sunday), a time inside a spring gap moves forward, a time that happens twice counts the
 * first, and an occurrence at exactly `now` is already due, so it is not the next one.
 * 2026-11-25 is a Wednesday; Europe/Istanbul is UTC+3 all year.
 */
class NextOccurrenceTest {
    private fun next(
        days: List<Int>,
        time: String,
        zone: String,
        now: String,
    ) = nextOccurrence(days, time, zone, Instant.parse(now))

    @Test
    fun should_fireToday_when_theTimeIsStillAhead() {
        // Given / When
        val at = next(listOf(3), "18:00", "Europe/Istanbul", "2026-11-25T07:00:00Z")

        // Then
        assertEquals(Instant.parse("2026-11-25T15:00:00Z"), at)
    }

    @Test
    fun should_fireTheNextChosenDay_when_todaysTimeHasPassed() {
        // Given / When: Wednesday 20:00 in Istanbul
        val at = next(listOf(1, 5), "18:00", "Europe/Istanbul", "2026-11-25T17:00:00Z")

        // Then: Friday
        assertEquals(Instant.parse("2026-11-27T15:00:00Z"), at)
    }

    @Test
    fun should_fireTheNextChosenDay_when_todayIsNotChosen() {
        // Given / When
        val at = next(listOf(5), "18:00", "Europe/Istanbul", "2026-11-25T07:00:00Z")

        // Then
        assertEquals(Instant.parse("2026-11-27T15:00:00Z"), at)
    }

    @Test
    fun should_fireAWeekAhead_when_onlyTodayIsChosenAndItHasPassed() {
        // Given / When
        val at = next(listOf(3), "18:00", "Europe/Istanbul", "2026-11-25T17:00:00Z")

        // Then
        assertEquals(Instant.parse("2026-12-02T15:00:00Z"), at)
    }

    @Test
    fun should_notCountAnOccurrenceAtExactlyNow_when_findingTheNextOne() {
        // Given: the server sends an occurrence at or before now, so one at now is already due
        val now = "2026-11-25T15:00:00Z"

        // When
        val at = next(listOf(3), "18:00", "Europe/Istanbul", now)
        val justBefore = next(listOf(3), "18:00", "Europe/Istanbul", "2026-11-25T14:59:59Z")

        // Then
        assertEquals(Instant.parse("2026-12-02T15:00:00Z"), at)
        assertEquals(Instant.parse(now), justBefore)
    }

    @Test
    fun should_numberTheWeekAsTheServerDoes_when_mondayIsOneAndSundayIsSeven() {
        // Given / When
        val sunday = next(listOf(7), "18:00", "Europe/Istanbul", "2026-11-25T07:00:00Z")
        val monday = next(listOf(1), "18:00", "Europe/Istanbul", "2026-11-25T07:00:00Z")

        // Then
        assertEquals(Instant.parse("2026-11-29T15:00:00Z"), sunday)
        assertEquals(Instant.parse("2026-11-30T15:00:00Z"), monday)
    }

    @Test
    fun should_returnNull_when_noDayIsChosen() {
        // Given / When / Then
        assertNull(next(emptyList(), "18:00", "Europe/Istanbul", "2026-11-25T07:00:00Z"))
    }

    @Test
    fun should_moveForward_when_theTimeFallsInTheSpringGap() {
        // Given / When: 01:30 does not exist in London on Sunday 2026-03-29
        val at = next(listOf(7), "01:30", "Europe/London", "2026-03-28T12:00:00Z")

        // Then: 02:30 BST
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), at)
        assertEquals("02:30", at!!.atZone(ZoneId.of("Europe/London")).toLocalTime().toString())
    }

    @Test
    fun should_fireAtTheFirstInstant_when_theTimeHappensTwiceInTheAutumn() {
        // Given / When: 01:30 happens at 00:30Z (BST) and again at 01:30Z (GMT) on 2026-10-25
        val before = next(listOf(7), "01:30", "Europe/London", "2026-10-24T12:00:00Z")
        val between = next(listOf(7), "01:30", "Europe/London", "2026-10-25T00:45:00Z")

        // Then: the first one, and once it has gone the next week, not the repeat
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), before)
        assertEquals(Instant.parse("2026-11-01T01:30:00Z"), between)
    }

    @Test
    fun should_keepTheSameOffset_when_istanbulHasHadNoClockChangeSince2016() {
        // Given / When: the EU change days, 2026-03-29 and 2026-10-25, 18:00 in Istanbul
        val spring = next(listOf(7), "18:00", "Europe/Istanbul", "2026-03-28T00:00:00Z")
        val autumn = next(listOf(7), "18:00", "Europe/Istanbul", "2026-10-24T00:00:00Z")

        // Then: UTC+3 both times
        assertEquals(Instant.parse("2026-03-29T15:00:00Z"), spring)
        assertEquals(Instant.parse("2026-10-25T15:00:00Z"), autumn)
    }

    @Test
    fun should_readTheDayInTheGivenZone_when_theDeviceIsElsewhere() {
        // Given: Auckland is already Thursday while Istanbul is still Wednesday afternoon
        val device = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
        try {
            // When
            val at = next(listOf(3), "18:00", "Europe/Istanbul", "2026-11-25T12:00:00Z")

            // Then
            assertEquals(Instant.parse("2026-11-25T15:00:00Z"), at)
        } finally {
            TimeZone.setDefault(device)
        }
    }
}
