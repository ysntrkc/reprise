package com.reprise.core.equipment

import com.reprise.core.jsRound
import com.reprise.core.units.inSessionDomain
import com.reprise.core.units.storableKg
import kotlin.math.abs
import kotlin.math.max

/*
 * The weight chips beside a set. Port of `web/src/features/equipment/chips.ts`. A chip's tap writes
 * its number into the set, so every figure is made in integer grams: float drift would be persisted.
 */

/**
 * A row of tappable weights is a shortlist around what the user is doing, not a catalogue: Used,
 * Current and Next chips are never dropped, and only Reachable ones are trimmed to this many.
 */
private const val CHIP_ROW_LIMIT = 12

enum class ChipState {
    /** Lifted here. */
    USED,

    /** In the readout. */
    CURRENT,

    /** The dashed next jump. */
    NEXT,

    /** The rack can load it, but it has never been lifted here. */
    REACHABLE,
}

data class Chip(
    val weightKg: Double,
    val state: ChipState,
)

private fun toGrams(kg: Double): Double = jsRound(kg * 1000)

/**
 * The chips for a set, from three rules in order: a described rack BOUNDS what is offered; history
 * RANKS and labels it; nothing bounds what is TYPED, so the current value is always present. The rack
 * constrains the shortcuts, never the input. Precedence: Current, then Used, then Next, then Reachable.
 * The input and output are rungs. Preserve history at the complete load's precision.
 */
fun chipsFor(
    observed: Observed?,
    rack: RackEntry?,
    currentKg: Double?,
    excludedToday: List<Double>,
    hands: Int = 1,
): List<Chip> {
    if (observed == null) return emptyList()
    val top = observed.rangeKg.second
    val jump = observed.smallestJumpKg
    val nextGrams = jump?.let { toGrams(top) + toGrams(it) }
    val nextKg = nextGrams?.div(1000)
    // The ceiling only bounds a Plentiful rack: the next jump plus two more steps.
    val ceilingGrams = (nextGrams ?: toGrams(top)) + 2 * toGrams(jump ?: 0.0)
    // Round history-derived chips at the complete load's precision. Described rack chips keep
    // their usual per-rung rounding so the same rack rung shares a hidden key across modes.
    val raw =
        if (rack == null) {
            (observed.weights + listOfNotNull(nextKg)).map { storableKg(it * hands) / hands }
        } else {
            ladderFor(rack, ceilingGrams / 1000).map(::storableKg)
        }
    // Exclusions match the quantised chip, since the ladder matched them by raw sub-units.
    val excludedRack =
        rack
            ?.exclusions
            .orEmpty()
            .map { storableKgIn(it, rack!!.unit) }
            .toSet()
    val offered = raw.distinct().filter { it !in excludedRack && inSessionDomain(it * hands) }

    val excluded = excludedToday.toSet()
    val used = observed.weights.toSet()
    val chips =
        offered.filter { it !in excluded }.map { weightKg ->
            val state =
                when (weightKg) {
                    currentKg -> ChipState.CURRENT
                    in used -> ChipState.USED
                    nextKg -> ChipState.NEXT
                    else -> ChipState.REACHABLE
                }
            Chip(weightKg, state)
        }

    val anchorKg = currentKg ?: nextKg ?: top
    val meaningful = chips.filter { it.state != ChipState.REACHABLE }
    val reachable =
        chips
            .filter { it.state == ChipState.REACHABLE }
            .sortedBy { abs(it.weightKg - anchorKg) }
            .take(max(0, CHIP_ROW_LIMIT - meaningful.size))
    val bounded = meaningful + reachable
    // A typed weight the ladder does not contain is still the current value.
    val withCurrent =
        if (currentKg != null &&
            bounded.none { it.weightKg == currentKg }
        ) {
            bounded + Chip(currentKg, ChipState.CURRENT)
        } else {
            bounded
        }
    return withCurrent.sortedBy { it.weightKg }
}
