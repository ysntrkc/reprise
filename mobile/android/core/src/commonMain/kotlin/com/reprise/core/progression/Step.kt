package com.reprise.core.progression

import com.reprise.core.MirrorRow
import com.reprise.core.equipment.ExerciseKey
import com.reprise.core.equipment.NativeRackEntry
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.kgOfSub
import com.reprise.core.equipment.observeLadder
import com.reprise.core.equipment.selectEntry
import com.reprise.core.equipment.subsFor
import com.reprise.core.equipment.valueOfSub
import com.reprise.core.jsRound
import com.reprise.core.units.LB_PER_KG
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.fromLbHundredths
import com.reprise.core.units.inSessionDomain
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlin.math.floor
import kotlin.math.max

/*
 * The next load up or down, from the described rack, the steps learned here, or a default. Port of
 * `web/src/features/progression/step.ts`. Loads move in integer sub-units: grams for kilograms,
 * hundredths of a pound for pounds.
 */

data class StepPlace(
    val id: String,
    val name: String,
    val rack: List<RackEntry>?,
    val unreadKinds: List<String> = emptyList(),
)

/** [unit] is the account's display unit, passed in: this reads no storage. */
data class StepInput(
    val baseKg: Double,
    val bodyweight: Boolean,
    val perSide: Boolean,
    val equipment: String?,
    val unit: WeightUnit,
    val place: StepPlace?,
    val exerciseId: String,
    val sessions: List<MirrorRow>,
)

@Serializable
@JsonClassDiscriminator("kind")
sealed interface StepResult {
    @Serializable
    @SerialName("STEP")
    data class Step(
        val weightKg: Double,
        val source: StepSource,
    ) : StepResult

    @Serializable
    @SerialName("TOP_OF_RACK")
    data class TopOfRack(
        val placeName: String,
    ) : StepResult

    @Serializable
    @SerialName("FLOOR")
    data class Floor(
        val source: StepSource,
    ) : StepResult
}

private fun grams(kg: Double): Double = jsRound(kg * 1000)

private fun storedKg(grams: Double): Double = jsRound(grams / 10) / 100

private fun defaultGrams(equipment: String?): Double =
    when (equipment?.lowercase()) {
        "dumbbell" -> 2000.0
        "kettlebells" -> 4000.0
        "cable", "machine" -> 5000.0
        else -> 2500.0
    }

/** Equipment that gets a pound default on a pound account; everything else keeps its metric default. */
private const val LB_DEFAULT_HUNDREDTHS = 500.0

private fun hasLbDefault(equipment: String?) = equipment?.lowercase() in setOf("barbell", "dumbbell")

/** A step in a grid of integer sub-units. */
internal class Grid(
    val jump: Double,
    val toSub: (Double) -> Double,
    val toKg: (Double) -> Double,
)

private fun kgGrid(jump: Double) = Grid(jump, ::grams, ::storedKg)

// A stored kg maps to the display grid (0.1 lb) first, so 61.23 kg is 135.0 lb and the load steps as a whole.
private val LB_GRID = Grid(LB_DEFAULT_HUNDREDTHS, { jsRound(it * LB_PER_KG * 10) * 10 }, ::fromLbHundredths)

private fun kgOf(
    value: Double,
    unit: WeightUnit,
) = if (unit == WeightUnit.LB) value / LB_PER_KG else value

/** Completed sessions with drop sets and the other side's sets removed, for the learned step. */
private fun filtered(
    sessions: List<MirrorRow>,
    perSide: Boolean,
): List<JsonObject> =
    sessions.map { it.data }.filter { it.textOf("status") == "COMPLETED" }.map { data ->
        val exercises =
            (data["exercises"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().map { exercise ->
                val sets =
                    (exercise["sets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter { set ->
                        val type = set["setType"]
                        val drop = type is JsonPrimitive && type.isString && type.content == "DROP"
                        val sided =
                            (set["perSide"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull == true
                        !drop && sided == perSide
                    }
                JsonObject(exercise + ("sets" to JsonArray(sets)))
            }
        JsonObject(data + ("exercises" to JsonArray(exercises)))
    }

private fun JsonObject.textOf(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal class RackRungs(
    val subs: DoubleArray,
    val unit: WeightUnit,
    val native: Boolean,
)

internal class Tier(
    val source: StepSource,
    val grid: Grid?,
    val rack: RackRungs?,
)

/** The rack source, naming the chosen rung in the rack's own unit when the rack is native. */
private fun rackSource(
    tier: Tier,
    sub: Double,
): StepSource {
    val rack = tier.rack
    if (rack == null || !rack.native) return tier.source
    return (tier.source as StepSource.Rack).copy(rung = Rung(valueOfSub(sub, rack.unit), rack.unit))
}

private fun rackTier(input: StepInput): Tier? {
    val place = input.place ?: return null
    val entry = selectEntry(place.rack.orEmpty(), input.equipment, place.unreadKinds) ?: return null
    // Plentiful is the only unbounded mode: begin at the higher of the current load and the rack base,
    // and allow one rung plus every exclusion, so exclusions cannot fake a top of rack.
    val unit = entry.unit
    val native = entry is NativeRackEntry
    val stride = kgOf(entry.step ?: 0.0, unit).takeIf { it != 0.0 } ?: (defaultGrams(input.equipment) / 1000)
    val base = kgOf(entry.base, unit)
    // A dumbbell weight logged as a total is a pair of the rack's rungs: step that pair, not one bell.
    val hands = if (input.equipment?.lowercase() == "dumbbell" && !input.perSide) 2 else 1
    // A native rung is the converted whole load, which can sit a hair above the unit-free ceiling: pad it.
    val ceilingKg = max(input.baseKg / hands, base) + (entry.exclusions.size + 1) * stride + if (native) 0.05 else 0.0
    val rungs = subsFor(entry, ceilingKg).subs
    if (rungs.isEmpty()) return null
    val subs = if (hands == 1) rungs else DoubleArray(rungs.size) { rungs[it] * hands }
    return Tier(StepSource.Rack(place.name), null, RackRungs(subs, unit, native))
}

internal fun tier(input: StepInput): Tier {
    if (!input.bodyweight && input.place != null) {
        rackTier(input)?.let { return it }
        val key = ExerciseKey.ById(input.exerciseId)
        val observed = observeLadder(filtered(input.sessions, input.perSide), input.place.id, key)
        val jump = observed?.smallestJumpKg
        if (jump != null && jump > 0) {
            val jumpGrams = grams(jump)
            // A one-off gap (60 → 80 kg) is not an increment. The bound is the metric default, never the
            // display unit's: a pound account must not shrink what counts as an outlier.
            if (jumpGrams >= 10 && jumpGrams <= 2 * defaultGrams(input.equipment)) {
                return Tier(StepSource.Learned(observed.sessions), kgGrid(jumpGrams), null)
            }
        }
    }
    if (input.unit == WeightUnit.LB && hasLbDefault(input.equipment)) {
        return Tier(StepSource.Default(input.equipment, WeightUnit.LB), LB_GRID, null)
    }
    return Tier(StepSource.Default(input.equipment), kgGrid(defaultGrams(input.equipment)), null)
}

private fun rungKg(
    sub: Double,
    unit: WeightUnit,
) = storedKg(grams(kgOfSub(sub, unit)))

fun stepUp(input: StepInput): StepResult {
    val resolved = tier(input)
    resolved.rack?.let { rack ->
        val storedBase = storedKg(grams(input.baseKg))
        val next = rack.subs.firstOrNull { rungKg(it, rack.unit) > storedBase }
        // A legal rack can reach past numeric(6,2): the physical top is not a storable target, so hold.
        return if (next == null || !inSessionDomain(kgOfSub(next, rack.unit))) {
            StepResult.TopOfRack(input.place!!.name)
        } else {
            StepResult.Step(rungKg(next, rack.unit), rackSource(resolved, next))
        }
    }
    // The next target is the whole load in the grid's own unit plus one step, converted once.
    val grid = resolved.grid!!
    val target = grid.toKg(grid.toSub(input.baseKg) + grid.jump)
    // No hardware top here, only the storage limit: Floor is the "no step" answer, so the caller holds.
    return if (inSessionDomain(target)) StepResult.Step(target, resolved.source) else StepResult.Floor(resolved.source)
}

/** Pyramid deloads move one rung; scalar deloads keep their 90 % policy ([stepDown]). */
fun stepDownOne(input: StepInput): StepResult {
    val resolved = tier(input)
    resolved.rack?.let { rack ->
        val storedBase = storedKg(grams(input.baseKg))
        for (i in rack.subs.indices.reversed()) {
            val weightKg = rungKg(rack.subs[i], rack.unit)
            if (weightKg > 0 && weightKg < storedBase && inSessionDomain(weightKg)) {
                return StepResult.Step(weightKg, rackSource(resolved, rack.subs[i]))
            }
        }
        return StepResult.Floor(resolved.source)
    }
    val grid = resolved.grid!!
    val weightKg = grid.toKg(grid.toSub(input.baseKg) - grid.jump)
    val ok = weightKg > 0 && weightKg < input.baseKg && inSessionDomain(weightKg)
    return if (ok) StepResult.Step(weightKg, resolved.source) else StepResult.Floor(resolved.source)
}

/** A deload to 90 %: the heaviest rung at or below it, or the grid step at or below it. */
fun stepDown(input: StepInput): StepResult {
    val resolved = tier(input)
    val base = grams(input.baseKg)
    val target = floor(base * 0.9)
    resolved.rack?.let { rack ->
        val storedBase = storedKg(base)
        val rung =
            rack.subs.lastOrNull { sub ->
                val kg = kgOfSub(sub, rack.unit)
                grams(kg) <= target && storedKg(grams(kg)) < storedBase
            }
        if (rung == null) return StepResult.Floor(resolved.source)
        return StepResult.Step(rungKg(rung, rack.unit), rackSource(resolved, rung))
    }
    val grid = resolved.grid!!
    val current = grid.toSub(input.baseKg)
    val candidate = floor(floor(current * 0.9) / grid.jump) * grid.jump
    val down = if (candidate >= current) current - grid.jump else candidate
    return if (down <= 0) StepResult.Floor(resolved.source) else StepResult.Step(grid.toKg(down), resolved.source)
}
