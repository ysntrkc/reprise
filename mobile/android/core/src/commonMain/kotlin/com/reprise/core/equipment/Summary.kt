package com.reprise.core.equipment

import com.reprise.core.jsString
import com.reprise.core.lenient
import com.reprise.core.number
import com.reprise.core.objects
import com.reprise.core.string
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import kotlinx.serialization.json.JsonObject

/*
 * What a place has taught the app, and how a rack entry reads on the Places screen. Port of
 * `web/src/features/equipment/summary.ts`. Display only, never a chip source: nothing here returns a
 * shape a suggestion could consume.
 */

data class KindSummary(
    val kind: String,
    val smallestJumpKg: Double?,
    val rangeKg: Pair<Double, Double>?,
    /** False is "never trained here": the card says "no barbell seen". */
    val seen: Boolean,
)

data class PlaceSummary(
    val kinds: List<KindSummary>,
    val sessions: Int,
)

/** One session's weights by kind, or null when the document does not read. */
private fun weightsByKind(
    session: JsonObject,
    placeId: String,
    kindOf: (String) -> String?,
    kinds: Set<String>,
): List<Pair<String, Double>>? =
    lenient {
        val place = session.string("placeId")
        val exercises =
            session.objects("exercises").map { exercise ->
                exercise.string("exerciseId") to exercise.objects("sets").map { it.number("weightKg") }
            }
        if (place != placeId) return@lenient emptyList()
        exercises.flatMap { (exerciseId, weights) ->
            val kind = exerciseId?.let(kindOf)?.takeIf { it in kinds } ?: return@flatMap emptyList()
            weights.filter { it != null && it > 0 }.map { kind to it!! }
        }
    }

/**
 * The "Learned" grid. No session floor, unlike [observeLadder]: a card that says "from 1 session" is
 * not suggesting anything.
 */
fun summariseByKind(
    sessions: List<JsonObject>,
    placeId: String,
    kindOf: (String) -> String?,
    kinds: List<String>,
): PlaceSummary {
    val byKind = kinds.associateWith { linkedSetOf<Double>() }
    var count = 0
    for (session in sessions) {
        val found = weightsByKind(session, placeId, kindOf, byKind.keys).orEmpty()
        found.forEach { (kind, weight) -> byKind.getValue(kind) += weight }
        if (found.isNotEmpty()) count += 1
    }
    val summaries =
        kinds.map { kind ->
            val weights = byKind.getValue(kind).sorted()
            if (weights.isEmpty()) {
                KindSummary(kind, null, null, seen = false)
            } else {
                KindSummary(kind, smallestJumpKg(weights), weights.first() to weights.last(), seen = true)
            }
        }
    return PlaceSummary(summaries, count)
}

data class RackDescription(
    val kind: String,
    val detail: String,
    val weights: String,
)

/** The editor's preview ceiling for a Plentiful rack. */
private const val PREVIEW_CEILING_KG = 200.0

private fun inventoryOf(
    entry: RackEntry,
    show: (Double) -> String,
    bare: (Double) -> String,
): String =
    when (entry.mode) {
        RackMode.COUNT -> {
            val sizes =
                entry.plates
                    .map { it.size }
                    .distinct()
                    .size
            "$sizes plate size${if (sizes == 1) "" else "s"}"
        }

        RackMode.RANGE -> {
            if (entry.min == null ||
                entry.max == null
            ) {
                "Range not set"
            } else {
                "${bare(entry.min!!)}–${show(entry.max!!)} range"
            }
        }

        RackMode.PLENTIFUL -> {
            "Full rack · ${entry.step?.let { "${show(it)} jumps" } ?: "Jump not set"}"
        }
    }

/**
 * A rack entry as the Places screen reads it. A legacy entry shows in the account [unit]; a native one
 * in its OWN unit, whatever the account's: "135 lb" is what the rack is, not a conversion of it.
 */
fun describeRack(
    entry: RackEntry,
    unit: WeightUnit = WeightUnit.KG,
): RackDescription {
    val base =
        when (entry.kind) {
            "BARBELL" -> "bar"
            "LOADABLE_DUMBBELL", "FIXED_DUMBBELL" -> "handles"
            else -> "base"
        }
    val native = entry is NativeRackEntry
    val show = { value: Double -> if (native) "${jsString(value)} ${entry.unit.label}" else formatWeight(value, unit) }
    val bare = { value: Double -> jsString(if (native) value else toDisplay(value, unit)) }
    val (loads, subs) = subsFor(entry, PREVIEW_CEILING_KG).let { it.loads to it.subs }
    val count = subs.size
    val top =
        subs.lastOrNull()?.takeIf { entry.mode == RackMode.PLENTIFUL }?.let {
            if (native) show(valueOfSub(it, loads.unit)) else formatWeight(kgOfSub(it, loads.unit), unit)
        }
    return RackDescription(
        kind = kindName(entry.kind),
        detail = "${show(entry.base)} $base · ${inventoryOf(entry, show, bare)}",
        weights = "$count weight${if (count == 1) "" else "s"}${top?.let { " up to $it" } ?: ""}",
    )
}
