package com.reprise.core.session

import com.reprise.core.equipment.storableLoadKg
import com.reprise.core.progression.StepInput
import com.reprise.core.progression.tier
import com.reprise.core.units.inSessionDomain
import kotlinx.serialization.Serializable
import kotlin.math.floor

/*
 * Warm-up rungs below a working weight, on the same steps progression uses. Port of
 * `web/src/features/session/warmups.ts`.
 */

@Serializable
data class WarmupRung(
    val weightKg: Double,
    val reps: Int,
)

private val FRACTIONS = listOf(0.4 to 5, 0.6 to 3, 0.8 to 2)

/**
 * The bar for ten, then 40 %, 60 % and 80 % of [workingKg] rounded down to a rung the rack or the step
 * grid can load. A rung at or below the bar, at or above the working weight, or repeated is left out.
 */
fun warmupRungs(
    workingKg: Double,
    barKg: Double?,
    input: StepInput,
): List<WarmupRung> {
    val floorKg = barKg ?: 0.0
    if (!workingKg.isFinite() || workingKg <= floorKg) return emptyList()
    val resolved = tier(input)
    val rungs = mutableListOf<WarmupRung>()
    if (barKg != null && barKg > 0 && inSessionDomain(barKg)) rungs += WarmupRung(barKg, 10)
    for ((fraction, reps) in FRACTIONS) {
        val target = workingKg * fraction
        val rack = resolved.rack
        val grid = resolved.grid
        val weightKg =
            when {
                rack != null -> {
                    rack.subs
                        .map { storableLoadKg(it, rack.unit) }
                        .takeWhile { it <= target }
                        .lastOrNull()
                }

                grid != null -> {
                    grid.toKg(floor(grid.toSub(target) / grid.jump) * grid.jump)
                }

                else -> {
                    null
                }
            }
        val usable = weightKg != null && weightKg > floorKg && weightKg < workingKg && inSessionDomain(weightKg)
        if (usable && rungs.none { it.weightKg == weightKg }) rungs += WarmupRung(weightKg!!, reps)
    }
    return rungs
}
