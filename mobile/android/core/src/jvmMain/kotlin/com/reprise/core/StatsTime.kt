package com.reprise.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

fun todayIn(
    now: Instant,
    zone: ZoneId,
): CalendarDate = now.atZone(zone).let { CalendarDate(it.year, it.monthValue, it.dayOfMonth) }

fun formatTime(
    epochMs: Long,
    zone: ZoneId,
): String = TIME_FORMAT.withZone(zone).format(Instant.ofEpochMilli(epochMs))
