package com.reprise.core

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/*
 * Calendar arithmetic on `YYYY-MM-DD` strings in UTC, and `Date.parse` for the stamps the server
 * writes. The strings are already local calendar dates, so no time zone can shift them.
 */

const val DAY_MS = 86_400_000L

private val ISO_DAY = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

/** Days since 1970-01-01 (Howard Hinnant's `days_from_civil`). */
internal fun epochDay(
    year: Int,
    month: Int,
    day: Int,
): Long {
    val y = (if (month <= 2) year - 1 else year).toLong()
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}

/** `YYYY-MM-DD` of an epoch day (`civil_from_days`). */
internal fun isoDay(epochDay: Long): String {
    val z = epochDay + 719468
    val era = z.floorDiv(146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
}

/** The epoch day of `YYYY-MM-DD`, or null for anything else. */
internal fun epochDayOf(iso: String): Long? =
    ISO_DAY.find(iso)?.destructured?.let { (y, m, d) -> epochDay(y.toInt(), m.toInt(), d.toInt()) }

/**
 * Milliseconds since the epoch, as `Date.parse` reads a day (UTC midnight) or an ISO stamp with an
 * offset; NaN for anything else.
 */
@OptIn(ExperimentalTime::class)
fun parseMillis(value: String): Double {
    epochDayOf(value)?.let { return (it * DAY_MS).toDouble() }
    return runCatching { Instant.parse(value).toEpochMilliseconds().toDouble() }.getOrDefault(Double.NaN)
}

data class CalendarDate(
    val year: Int,
    val month: Int,
    val day: Int,
)

private const val MONTHS_PER_YEAR = 12

private fun daysInMonth(
    year: Int,
    month: Int,
): Int {
    val next = if (month == MONTHS_PER_YEAR) epochDay(year + 1, 1, 1) else epochDay(year, month + 1, 1)
    return (next - epochDay(year, month, 1)).toInt()
}

fun parseIsoDate(value: String): CalendarDate? {
    val (y, m, d) = ISO_DAY.matchEntire(value)?.destructured ?: return null
    val year = y.toInt()
    val month = m.toInt()
    val day = d.toInt()
    // Date.UTC maps 00–99 to 1900–1999, so those years fail the web's round-trip check.
    if (year < 100 || month !in 1..MONTHS_PER_YEAR || day !in 1..daysInMonth(year, month)) return null
    return CalendarDate(year, month, day)
}

fun toIsoDate(date: CalendarDate): String {
    val year = date.year.toString().padStart(4, '0')
    val month = date.month.toString().padStart(2, '0')
    val day = date.day.toString().padStart(2, '0')
    return "$year-$month-$day"
}

fun dayNumber(date: CalendarDate): Long = epochDay(date.year, date.month, date.day)

fun minusMonths(
    date: CalendarDate,
    months: Int,
): CalendarDate {
    val index = date.year * MONTHS_PER_YEAR + date.month - 1 - months
    val year = index.floorDiv(MONTHS_PER_YEAR)
    val month = index.mod(MONTHS_PER_YEAR) + 1
    return CalendarDate(year, month, minOf(date.day, daysInMonth(year, month)))
}

private val SHORT_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sept", "Oct", "Nov", "Dec")

fun formatCalendarDay(date: CalendarDate): String = "${date.day} ${SHORT_MONTHS[date.month - 1]} ${date.year}"

fun formatIsoDay(value: String): String = parseIsoDate(value)?.let(::formatCalendarDay) ?: value
