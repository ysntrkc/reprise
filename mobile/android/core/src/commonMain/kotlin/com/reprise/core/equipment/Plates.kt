package com.reprise.core.equipment

import com.reprise.core.jsRound
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min

/*
 * Which plates go on each side of a bar. Port of `web/src/lib/plates.ts`.
 */

/** The bar most gyms have, and the two lighter ones people use. */
const val DEFAULT_BAR_KG = 20.0
val BAR_OPTIONS = listOf(20.0, 15.0, 10.0)
val DEFAULT_PLATES = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)

/** The same for a pound rack that described no plates: pounds, never converted from the kg set. */
val BAR_OPTIONS_LB = listOf(45.0, 35.0, 15.0)
val DEFAULT_PLATES_LB = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5, 1.25)

/** A count no load can use up: the Plentiful mode, where the web writes `Infinity`. */
const val UNLIMITED = Int.MAX_VALUE

/** A plate size and how many are available; `sizeKg` holds pounds for a pound rack, as in the web. */
data class Plate(
    val sizeKg: Double,
    val count: Int,
)

data class PlateResult(
    /** Heaviest first, repeated as needed. One side only. */
    val perSide: List<Double>,
    /**
     * Target minus achieved: positive when the plates cannot reach the target, negative when the bar
     * alone exceeds it. Never rounded away, or the user loads something other than the screen says.
     */
    val remainderKg: Double,
)

/** Every size available without limit. */
fun unlimited(sizes: List<Double>): List<Plate> = sizes.map { Plate(it, UNLIMITED) }

/** Grams: 2.5 and 1.25 kg plates are where binary floating point starts leaving remainders. */
private fun toGrams(kg: Double): Double = jsRound(kg * 1000)

/** One storableKg rounding moves the total by at most 5 g, so at most 2.5 g a side; 3 g covers it. */
private const val ROUNDING_SLACK_GRAMS = 3.0

private tailrec fun gcd(
    a: Double,
    b: Double,
): Double = if (b == 0.0) a else gcd(b, a % b)

private class Sized(
    val sizeKg: Double,
    val grams: Int,
    val count: Int,
)

/**
 * The plates (heaviest first) whose per-side total is the greatest reachable one not above [capGrams].
 * Greedy strands load when counts are limited (15×1 + 10×2 cannot make 20 greedily), so this is a
 * bounded subset-sum, layered from the lightest size up, and the plates are then picked heaviest first
 * wherever the lighter ones can finish the job: what greedy returned whenever greedy was right.
 */
private fun bestPerSide(
    capGrams: Double,
    available: List<Plate>,
): List<Double> {
    val usable = available.filter { toGrams(it.sizeKg) > 0 && it.count > 0 }
    // Search in units of the sizes' common divisor (1250 g for a standard kg set), not single grams.
    val unit = usable.fold(0.0) { g, p -> gcd(g, toGrams(p.sizeKg)) }.takeIf { it != 0.0 } ?: 1.0
    val target = floor(capGrams / unit)
    val plates =
        usable
            .map {
                val grams = toGrams(it.sizeKg) / unit
                Sized(it.sizeKg, grams.toInt(), min(it.count.toDouble(), floor(target / grams)).toInt())
            }.sortedBy { it.grams }
    // No load above the inventory's own total exists, so a far-away target costs no more than that.
    val cap = min(target, plates.sumOf { it.count.toDouble() * it.grams }).toInt()
    var prev = BooleanArray(cap + 1).also { it[0] = true }
    val away = IntArray(cap + 1)
    val steps =
        plates.map { plate ->
            val before = prev
            val layer = BooleanArray(cap + 1)
            for (s in 0..cap) {
                away[s] =
                    when {
                        before[s] -> 0
                        s >= plate.grams && away[s - plate.grams] < plate.count -> away[s - plate.grams] + 1
                        else -> plate.count + 1
                    }
                layer[s] = away[s] <= plate.count
            }
            prev = layer
            plate to before
        }
    var left = cap
    while (!prev[left]) left -= 1
    val perSide = mutableListOf<Double>()
    for ((plate, before) in steps.asReversed()) {
        var n = min(plate.count, left / plate.grams)
        while (!before[left - n * plate.grams]) n -= 1
        repeat(n) { perSide += plate.sizeKg }
        left -= n * plate.grams
    }
    return perSide
}

fun platesPerSide(
    targetKg: Double,
    barKg: Double,
    available: List<Plate>,
): PlateResult {
    val loadGrams = toGrams(targetKg) - toGrams(barKg)
    if (loadGrams <= 0) return PlateResult(emptyList(), loadGrams / 1000)
    // An odd gram cannot split across two sides; it falls into the remainder.
    val perSide = bestPerSide(floor(loadGrams / 2) + ROUNDING_SLACK_GRAMS, available)
    val achievedGrams = toGrams(barKg) + 2 * perSide.sumOf(::toGrams)
    // A load within one rounding of the plate set is that set's storable rendering, not a shortfall.
    val gapGrams = toGrams(targetKg) - achievedGrams
    return PlateResult(perSide, if (abs(gapGrams) <= 2 * ROUNDING_SLACK_GRAMS - 1) 0.0 else gapGrams / 1000)
}
