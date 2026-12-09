package com.reprise.app.settings

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

fun waitingText(count: Int): String =
    when (count) {
        0 -> "No changes waiting"
        1 -> "1 change waiting"
        else -> "$count changes waiting"
    }

/** Frame 06's "Last synced 14:02 · offline now", in the phone's own zone and locale. */
fun lastSyncedText(
    lastPulledAt: String?,
    online: Boolean,
    today: LocalDate,
    zone: ZoneId,
    locale: Locale,
): String {
    val synced = lastPulledAt?.let { Instant.parse(it).atZone(zone) }
    val shown =
        when {
            synced == null -> {
                "Never synced"
            }

            synced.toLocalDate() == today -> {
                "Last synced " + DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(synced)
            }

            else -> {
                "Last synced " +
                    DateTimeFormatter
                        .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                        .withLocale(locale)
                        .format(synced)
            }
        }
    return if (online) shown else "$shown · offline now"
}

/** The avatar's letter: the display name's, else the email's. */
fun initialOf(
    displayName: String?,
    email: String?,
): String? =
    listOfNotNull(displayName, email)
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?.first()
        ?.uppercase()
