package com.reprise.core.equipment

import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.units.LB_PER_KG
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.fromLbHundredths
import com.reprise.core.units.storableKg
import kotlin.math.floor

/*
 * Every weight a rack entry can reach. Port of `web/src/features/equipment/ladder.ts`. Sub-units are
 * whole numbers held in doubles, as in the web, so every sum and division lands where JavaScript's does.
 */

/** Integer sub-units per unit: grams for kilograms, hundredths of a pound for pounds. */
private fun subunits(unit: WeightUnit): Double = if (unit == WeightUnit.KG) 1000.0 else 100.0

fun toSub(
    value: Double,
    unit: WeightUnit,
): Double = jsRound(value * subunits(unit))

/**
 * A COMPLETE load in sub-units as the kg the server stores, converted once: pounds convert the whole
 * load and round to a hundredth, never plate by plate or step by step.
 */
fun storableLoadKg(
    sub: Double,
    unit: WeightUnit,
): Double = if (unit == WeightUnit.KG) storableKg(sub / 1000) else fromLbHundredths(sub)

/** The storable kg of a value written in the entry's own unit (an addition, exclusion or typed load). */
fun storableKgIn(
    value: Double,
    unit: WeightUnit,
): Double = storableLoadKg(toSub(value, unit), unit)

/** One entry in sub-units of its own unit. */
internal class Loads(
    entry: RackEntry,
) {
    val unit = entry.unit
    val mode = entry.mode
    val base = toSub(entry.base, unit)
    val step = entry.step?.let { toSub(it, unit) }
    val min = entry.min?.let { toSub(it, unit) }
    val max = entry.max?.let { toSub(it, unit) }
    val implementCount = entry.implementCount
    val plates = entry.plates.map { SubPlate(toSub(it.size, unit), it.count) }
    val additions = entry.additions.map { toSub(it, unit) }
    val exclusions = entry.exclusions.map { toSub(it, unit) }
}

internal class SubPlate(
    val size: Double,
    val count: Int,
)

/** How many of a stored total go on one end of one implement: per implement, then per end. */
private fun perEndCount(
    count: Int,
    implementCount: Int,
): Int = (count / (2L * implementCount)).toInt()

/**
 * How many of each plate go on ONE END of ONE implement. The stored count covers the whole pair
 * ("total, both handles"), so it divides by the implement count, then by two ends. This is why the
 * smallest step is twice the smallest plate. Legacy (kilogram) entries only: the plate calculator's tray.
 */
fun perEndInventory(entry: LegacyRackEntry): List<Plate> = perEndPlates(entry)

/** [perEndInventory] for either wire form, in the entry's OWN unit ([Plate.sizeKg] holds pounds for a pound entry). */
fun perEndPlates(entry: RackEntry): List<Plate> =
    entry.plates.map { Plate(it.size, perEndCount(it.count, entry.implementCount)) }.filter { it.count > 0 }

private fun perEnd(loads: Loads): List<SubPlate> =
    loads.plates.map { SubPlate(it.size, perEndCount(it.count, loads.implementCount)) }.filter { it.count > 0 }

private tailrec fun gcd(
    a: Double,
    b: Double,
): Double = if (b == 0.0) a else gcd(b, a % b)

/** Largest bitmap (one byte a cell) the exact dense pass will allocate; sparser inventories use sets. */
private const val DENSE_CELLS = 8_000_000

/** Every distinct total loadable on one end, in sub-units, ascending. Finite: the parse caps counts and sizes. */
private fun subsetSums(plates: List<SubPlate>): DoubleArray {
    val unit = plates.fold(0.0) { g, plate -> gcd(g, plate.size) }
    val total = plates.sumOf { it.size * it.count }
    return if (unit > 0 &&
        total / unit <= DENSE_CELLS
    ) {
        denseSums(plates, unit, (total / unit).toInt())
    } else {
        sparseSums(plates)
    }
}

/**
 * Exact bounded subset sums as a bitmap over multiples of the sizes' common divisor. One pass per
 * size, tracking the distance back to the nearest reachable sum, so the cost is sizes × span.
 */
private fun denseSums(
    plates: List<SubPlate>,
    unit: Double,
    span: Int,
): DoubleArray {
    var reach = BooleanArray(span + 1).also { it[0] = true }
    val away = IntArray(span + 1)
    for (plate in plates) {
        val w = (plate.size / unit).toInt()
        val count = plate.count
        val next = BooleanArray(span + 1)
        for (s in 0..span) {
            away[s] =
                when {
                    reach[s] -> 0
                    s >= w && away[s - w] < count -> away[s - w] + 1
                    else -> count + 1
                }
            next[s] = away[s] <= count
        }
        reach = next
    }
    return (0..span).filter { reach[it] }.map { it * unit }.toDoubleArray()
}

/** Sizes too sparse for a bitmap: the distinct sums themselves. */
private fun sparseSums(plates: List<SubPlate>): DoubleArray {
    var sums = setOf(0.0)
    for (plate in plates) {
        val next = sums.toMutableSet()
        for (sum in sums) for (n in 1..plate.count) next += sum + n * plate.size
        sums = next
    }
    return sums.sorted().toDoubleArray()
}

private fun steppedLadder(
    from: Double,
    to: Double,
    step: Double,
): DoubleArray {
    if (step <= 0 || to < from) return DoubleArray(0)
    return DoubleArray(floor((to - from) / step).toInt() + 1) { from + it * step }
}

/** The kg ceiling as sub-units of [unit], rounded down: a rung is wanted only at or below it. */
private fun ceilingSub(
    ceilingKg: Double,
    unit: WeightUnit,
): Double = if (unit == WeightUnit.KG) jsRound(ceilingKg * 1000) else floor(ceilingKg * LB_PER_KG * 100 + 1e-6)

private fun rungsOf(
    loads: Loads,
    ceilingKg: Double,
): DoubleArray =
    when (loads.mode) {
        RackMode.COUNT -> {
            subsetSums(perEnd(loads)).map { loads.base + 2 * it }.toDoubleArray()
        }

        RackMode.RANGE -> {
            if (loads.min == null || loads.max == null || loads.step == null) {
                DoubleArray(0)
            } else {
                steppedLadder(loads.min, loads.max, loads.step)
            }
        }

        // A Plentiful entry with no step has no opinion.
        RackMode.PLENTIFUL -> {
            loads.step?.let { steppedLadder(loads.base, ceilingSub(ceilingKg, loads.unit), it) }
                ?: DoubleArray(0)
        }
    }

/**
 * A rung's stored kg. Native pounds convert each COMPLETE load once; kilograms keep their gram value
 * unrounded, as the web's ladder always has (chips quantise).
 */
fun kgOfSub(
    sub: Double,
    unit: WeightUnit,
): Double = if (unit == WeightUnit.KG) sub / 1000 else storableLoadKg(sub, WeightUnit.LB)

fun valueOfSub(
    sub: Double,
    unit: WeightUnit,
): Double = sub / subunits(unit)

internal class RackSubs(
    val loads: Loads,
    val subs: DoubleArray,
)

/** The positive, non-excluded rungs as ascending sub-units: a maximum RANGE is a million rungs, so numbers only. */
internal fun subsFor(
    entry: RackEntry,
    ceilingKg: Double,
): RackSubs {
    val loads = Loads(entry)
    // rungsOf is ascending and unique already; only additions can break that.
    val generated = rungsOf(loads, ceilingKg)
    val merged =
        if (loads.additions.isEmpty()) {
            generated
        } else {
            (generated.asList() + loads.additions)
                .distinct()
                .sorted()
                .toDoubleArray()
        }
    val excluded = loads.exclusions.toSet()
    val subs = if (excluded.isEmpty()) merged else merged.filter { it !in excluded }.toDoubleArray()
    val first = subs.indexOfFirst { it > 0 }
    return RackSubs(loads, if (first < 0) DoubleArray(0) else subs.copyOfRange(first, subs.size))
}

/**
 * Every weight this entry can reach, in stored kg, ascending and deduplicated. [ceilingKg] bounds the
 * Plentiful mode only; Count and Range are finite by construction. An entry not yet filled in has no
 * rungs, never a spurious one, and a non-positive weight is never a rung. Pure: the rack editor
 * recomputes it on every keystroke.
 */
fun ladderFor(
    entry: RackEntry,
    ceilingKg: Double,
): List<Double> {
    val (loads, subs) = subsFor(entry, ceilingKg).let { it.loads to it.subs }
    return subs.map { kgOfSub(it, loads.unit) }
}

/** Every weight the entry can reach in its own unit, ascending: the rack editor's "Can reach" (`RackEditor`). */
fun reachIn(
    entry: RackEntry,
    ceilingKg: Double,
): List<Double> = subsFor(entry, ceilingKg).subs.map { valueOfSub(it, entry.unit) }

/** The entry's bar or base weight in its own unit. */
fun baseOf(entry: RackEntry): Double = entry.base

/**
 * A stored kg load as a figure in [unit]. For pounds the 0.1 lb candidate is used only when it is
 * exactly what that load stores as (61.23 kg is 135 lb, never 134.99); otherwise the unrounded
 * conversion keeps a real shortfall visible.
 */
fun kgToUnit(
    kg: Double,
    unit: WeightUnit,
): Double {
    if (unit == WeightUnit.KG) return kg
    val candidate = jsRound(kg * LB_PER_KG * 10) / 10
    return if (storableKgIn(candidate, WeightUnit.LB) == kg) candidate else kg * LB_PER_KG
}

/** A figure with its unit to the thousandth: a plate size is never rounded away (1.25 lb, 0.567 kg). */
fun formatIn(
    value: Double,
    unit: WeightUnit,
): String = "${jsString(jsRound(value * 1000) / 1000)} ${unit.label}"

/** The rack's own figure for a stored load, shown only when the rack's unit differs from the account's. */
fun rackFigure(
    kg: Double,
    rack: RackEntry?,
    accountUnit: WeightUnit,
): String? = if (rack == null || rack.unit == accountUnit) null else formatIn(kgToUnit(kg, rack.unit), rack.unit)
