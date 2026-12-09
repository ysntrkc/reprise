package com.reprise.core.reminder

import com.reprise.core.api.model.ReminderResponse

/*
 * The reminder's wording and day picker, ported from the web's `features/reminder/schedule.ts`.
 * Days are ISO weekdays, as the server numbers them: 1 = Monday to 7 = Sunday.
 */

private val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** The Settings row's one fact: the schedule, or "Off". Null while the list has not loaded. */
fun describeSchedule(reminders: List<ReminderResponse>?): String? {
    if (reminders == null) return null
    val reminder = reminders.firstOrNull()
    if (reminder == null || reminder.enabled != true) return "Off"
    val days = reminder.daysOfWeek.orEmpty()
    if (days.size == DAY_NAMES.size) return "Every day at ${reminder.timeOfDay}"
    val names = DAY_NAMES.filterIndexed { index, _ -> (index + 1) in days }
    return "${names.joinToString(" · ")} at ${reminder.timeOfDay}"
}

/** The days after pressing one, in week order; null when that would leave none (the server needs one). */
fun toggleDay(
    days: List<Int>,
    day: Int,
): List<Int>? =
    if (day in days) {
        days.filter { it != day }.ifEmpty { null }
    } else {
        (days + day).sorted()
    }

/** "Europe/Istanbul" -> "Istanbul": the zone's own city is what a person recognises. */
fun placeOf(zone: String): String = zone.substringAfterLast('/').replace('_', ' ')
