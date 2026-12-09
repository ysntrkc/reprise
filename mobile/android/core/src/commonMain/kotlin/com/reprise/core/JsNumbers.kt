package com.reprise.core

import kotlin.math.abs
import kotlin.math.floor

/*
 * The PWA's arithmetic runs on JavaScript numbers, and the shared cases pin its answers. Kotlin's own
 * `round` sends ties to even and its `toString` prints `135.0`; these three reproduce JavaScript, so a
 * ported rule gives the same load and the same text as the web.
 */

/** `Math.round`: the nearest integer, ties toward positive infinity (`-2.5` → `-2`). */
fun jsRound(x: Double): Double {
    if (!x.isFinite()) return x
    val down = floor(x)
    return if (x - down >= 0.5) down + 1 else down
}

/** `String(x)` for the values a screen shows: `135`, `82.5`, `0.30000000000000004`. */
fun jsString(x: Double): String =
    when {
        x == floor(x) && abs(x) < 1e15 -> x.toLong().toString()
        else -> x.toString()
    }

/** `x.toFixed(digits)` for the magnitudes a screen shows: halves away from zero, as JavaScript does. */
fun jsFixed(
    x: Double,
    digits: Int,
): String {
    var scale = 1L
    repeat(digits) { scale *= 10 }
    val units = jsRound(abs(x) * scale).toLong()
    val whole = (units / scale).toString()
    val fraction = (units % scale).toString().padStart(digits, '0')
    val sign = if (x < 0 && units != 0L) "-" else ""
    return if (digits == 0) "$sign$whole" else "$sign$whole.$fraction"
}
