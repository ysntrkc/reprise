package com.reprise.core.symptom

import com.reprise.core.DAY_MS
import com.reprise.core.isoDay
import com.reprise.core.parseMillis

/**
 * When an entry waits in the outbox: its own stamp, or one millisecond behind the newest parent
 * (its new issue, its unsent session) so the parent is pushed first. Parents with nothing queued
 * are null.
 */
fun symptomQueuedAt(
    retained: String,
    parentQueuedAt: List<String?>,
): String {
    val newestParent = parentQueuedAt.filterNotNull().maxOfOrNull { parseMillis(it) } ?: Double.NEGATIVE_INFINITY
    return isoMillis(maxOf(parseMillis(retained), newestParent + 1).toLong())
}

/** `Date.toISOString()`: always three fractional digits. */
private fun isoMillis(epochMillis: Long): String {
    val ofDay = epochMillis.mod(DAY_MS)
    val clock =
        listOf(ofDay / 3_600_000, ofDay / 60_000 % 60, ofDay / 1000 % 60).joinToString(":") {
            it.toString().padStart(2, '0')
        }
    return "${isoDay(epochMillis.floorDiv(DAY_MS))}T$clock.${(ofDay % 1000).toString().padStart(3, '0')}Z"
}
