package com.reprise.core.reminder

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

private const val DAYS_IN_WEEK = 7

/**
 * The first occurrence strictly after [now] of a weekly reminder, read in [zone] (not the device's):
 * [daysOfWeek] are ISO (1 = Monday to 7 = Sunday), [timeOfDay] is "HH:mm". Like the server's
 * `ReminderSchedule`, a time inside a spring gap moves forward and a time that happens twice counts
 * the first; an occurrence at exactly [now] is already due there, so it is not the next one.
 */
fun nextOccurrence(
    daysOfWeek: List<Int>,
    timeOfDay: String,
    zone: String,
    now: Instant,
): Instant? {
    val id = ZoneId.of(zone)
    val time = LocalTime.parse(timeOfDay)
    val today = now.atZone(id).toLocalDate()
    return (0..DAYS_IN_WEEK)
        .map { today.plusDays(it.toLong()) }
        .filter { it.dayOfWeek.value in daysOfWeek }
        .map { ZonedDateTime.of(it, time, id).toInstant() }
        .firstOrNull { it.isAfter(now) }
}
