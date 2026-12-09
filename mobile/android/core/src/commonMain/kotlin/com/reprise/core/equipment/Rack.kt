package com.reprise.core.equipment

import com.reprise.core.jsRound
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.floor

/*
 * The rack document as this client reads it, ported from `web/src/features/equipment/model.ts`.
 * `places.equipment` is a jsonb column the server validates for shape but does not interpret, so it
 * arrives as JSON and becomes typed only by passing through here. A place nobody has described has no
 * `equipment` key at all: the server omits nulls.
 */

enum class RackMode { PLENTIFUL, COUNT, RANGE }

/** A plate size in its entry's own unit, and how many the place owns in total, across every implement. */
data class RackPlate(
    val size: Double,
    val count: Int,
)

/**
 * One piece of equipment. Both wire forms share these fields here; they differ only in their names on
 * the wire (`baseKg` against `base`) and in whether a unit is stated.
 */
sealed interface RackEntry {
    val kind: String
    val mode: RackMode

    /** 1 for a barbell, 2 for a matched pair of dumbbells. Divides the inventory (`Ladder.kt`). */
    val implementCount: Int
    val base: Double
    val step: Double?
    val min: Double?
    val max: Double?
    val plates: List<RackPlate>
    val additions: List<Double>
    val exclusions: List<Double>
    val unit: WeightUnit
}

/** The legacy wire form: kilograms, `*Kg` names, no `unit`. Never rewritten to the native form. */
data class LegacyRackEntry(
    override val kind: String,
    override val mode: RackMode,
    override val base: Double,
    override val implementCount: Int,
    override val step: Double? = null,
    override val min: Double? = null,
    override val max: Double? = null,
    override val plates: List<RackPlate> = emptyList(),
    override val additions: List<Double> = emptyList(),
    override val exclusions: List<Double> = emptyList(),
) : RackEntry {
    override val unit: WeightUnit get() = WeightUnit.KG
}

/** The native wire form (sub-project 46): every number in [unit], never converted on read. */
data class NativeRackEntry(
    override val kind: String,
    override val mode: RackMode,
    override val unit: WeightUnit,
    override val base: Double,
    override val implementCount: Int,
    override val step: Double? = null,
    override val min: Double? = null,
    override val max: Double? = null,
    override val plates: List<RackPlate> = emptyList(),
    override val additions: List<Double> = emptyList(),
    override val exclusions: List<Double> = emptyList(),
) : RackEntry

/** At most this many plate sizes in one native entry: a rack editor row, not a catalogue. */
const val MAX_NATIVE_PLATE_SIZES = 12

/** Sanity bound on a native number, so integer sub-unit arithmetic is always safe. */
const val MAX_NATIVE_NUMBER = 100_000.0

/** No real gym owns more than 100 of one plate size; bounding it here keeps the ladder finite. */
const val MAX_PLATE_COUNT = 100

/** (kind, effective unit); a legacy entry is kilograms. */
fun identityOf(entry: RackEntry): String = "${entry.kind}|${entry.unit.label}"

/** An optional field that read: [value] is null when it is missing or null. A field that fails reads as no `Field`. */
private class Field(
    val value: Double?,
)

private fun JsonObject.has(key: String): Boolean = this[key].let { it != null && it !is JsonNull }

private fun JsonElement?.number(): Double? = (this as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private class Bounds(
    val positive: Boolean,
    val max: Double = Double.POSITIVE_INFINITY,
)

private fun Double.within(bounds: Bounds) = (if (bounds.positive) this > 0 else this >= 0) && this <= bounds.max

private fun JsonObject.required(
    key: String,
    bounds: Bounds,
): Double? = this[key].number()?.takeIf { it.within(bounds) }

/** zod's `.nullish()`: missing or null reads as null; anything else must pass. */
private fun JsonObject.optional(
    key: String,
    bounds: Bounds,
): Field? = if (!has(key)) Field(null) else this[key].number()?.takeIf { it.within(bounds) }?.let(::Field)

private fun JsonObject.numbers(
    key: String,
    bounds: Bounds,
): List<Double>? {
    if (!has(key)) return emptyList()
    val array = this[key] as? JsonArray ?: return null
    return array.map { it.number()?.takeIf { n -> n.within(bounds) } ?: return null }
}

private fun JsonElement?.integer(
    min: Int,
    max: Int,
): Int? = number()?.takeIf { it == floor(it) && it >= min && it <= max }?.toInt()

private fun JsonObject.plateList(
    sizeKey: String,
    sizeBounds: Bounds,
    maxSizes: Int,
): List<RackPlate>? {
    if (!has("plates")) return emptyList()
    val array = this["plates"] as? JsonArray ?: return null
    if (array.size > maxSizes) return null
    return array.map { element ->
        val plate = element as? JsonObject ?: return null
        val size = plate.required(sizeKey, sizeBounds) ?: return null
        val count = plate["count"].integer(0, MAX_PLATE_COUNT) ?: return null
        RackPlate(size, count)
    }
}

private fun JsonObject.mode(): RackMode? = text("mode")?.let { m -> RackMode.entries.firstOrNull { it.name == m } }

// shortcut: an implement count beyond Int range is unreadable here, where the web would read it; no rack has one.
private fun JsonObject.implementCount(): Int? = this["implementCount"].integer(1, Int.MAX_VALUE)

private val NON_NEGATIVE = Bounds(positive = false)
private val POSITIVE = Bounds(positive = true)
private val NATIVE_NON_NEGATIVE = Bounds(positive = false, max = MAX_NATIVE_NUMBER)
private val NATIVE_POSITIVE = Bounds(positive = true, max = MAX_NATIVE_NUMBER)

private fun JsonObject.plateRecords(): List<JsonObject> =
    (this["plates"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

private fun readNative(raw: JsonObject): NativeRackEntry? {
    // One entry is either form: a legacy name beside a unit is a mixed document, not kilograms.
    if (listOf("baseKg", "stepKg", "minKg", "maxKg").any(raw::has)) return null
    if (raw.plateRecords().any { it.has("sizeKg") }) return null
    val kind = raw.text("kind")?.takeIf { it.isNotEmpty() } ?: return null
    val mode = raw.mode() ?: return null
    val unit = WeightUnit.entries.firstOrNull { it.label == raw.text("unit") } ?: return null
    val base = raw.required("base", NATIVE_NON_NEGATIVE) ?: return null
    val implementCount = raw.implementCount() ?: return null
    val step = raw.optional("step", NATIVE_POSITIVE) ?: return null
    val min = raw.optional("min", NATIVE_NON_NEGATIVE) ?: return null
    val max = raw.optional("max", NATIVE_POSITIVE) ?: return null
    val plates = raw.plateList("size", NATIVE_POSITIVE, MAX_NATIVE_PLATE_SIZES) ?: return null
    val additions = raw.numbers("additions", NATIVE_POSITIVE) ?: return null
    val exclusions = raw.numbers("exclusions", NATIVE_POSITIVE) ?: return null
    val entry =
        NativeRackEntry(
            kind,
            mode,
            unit,
            base,
            implementCount,
            step.value,
            min.value,
            max.value,
            plates,
            additions,
            exclusions,
        )
    return entry.takeIf(::nativeIsValid)
}

private fun readLegacy(raw: JsonObject): LegacyRackEntry? {
    if (listOf("base", "step", "min", "max").any(raw::has)) return null
    if (raw.plateRecords().any { it.has("size") }) return null
    val kind = raw.text("kind")?.takeIf { it.isNotEmpty() } ?: return null
    val mode = raw.mode() ?: return null
    val base = raw.required("baseKg", NON_NEGATIVE) ?: return null
    val implementCount = raw.implementCount() ?: return null
    val step = raw.optional("stepKg", POSITIVE) ?: return null
    val min = raw.optional("minKg", NON_NEGATIVE) ?: return null
    val max = raw.optional("maxKg", POSITIVE) ?: return null
    val plates = raw.plateList("sizeKg", POSITIVE, Int.MAX_VALUE) ?: return null
    val additions = raw.numbers("additions", POSITIVE) ?: return null
    val exclusions = raw.numbers("exclusions", POSITIVE) ?: return null
    return LegacyRackEntry(
        kind,
        mode,
        base,
        implementCount,
        step.value,
        min.value,
        max.value,
        plates,
        additions,
        exclusions,
    )
}

/** Hundredths of the unit, if [value] is exactly representable there. */
private fun hundredths(value: Double): Double? {
    val scaled = value * 100
    val rounded = jsRound(scaled)
    return if (abs(scaled - rounded) < 1e-6) rounded else null
}

/** lb whole loads sit on the 0.1 lb grid and plate sizes on 0.05 lb: pairs then land on 0.1. Never rounded into validity. */
fun onGrid(
    value: Double,
    stepHundredths: Int,
): Boolean = hundredths(value)?.let { it % stepHundredths == 0.0 } ?: false

private fun nativeIsValid(entry: NativeRackEntry): Boolean {
    val sizes = entry.plates.map { it.size }
    if (sizes.toSet().size != sizes.size) return false
    if (entry.unit != WeightUnit.LB) return true
    val loads = listOfNotNull(entry.base, entry.step, entry.min, entry.max) + entry.additions + entry.exclusions
    return loads.all { onGrid(it, 10) } && sizes.all { onGrid(it, 5) }
}

/**
 * A modelled entry, or null. An entry naming a `unit` is read as the native form only; anything
 * malformed or from a future client is null and stays raw ([mergeRack] carries it, [unreadKinds]
 * makes selection treat it as present).
 */
private fun readEntry(entry: JsonElement): RackEntry? {
    val raw = entry as? JsonObject ?: return null
    return if (raw.has("unit")) readNative(raw) else readLegacy(raw)
}

/**
 * The read path. One malformed entry drops itself rather than the whole rack; duplicate identities
 * are all returned. Never persist the result in place of the stored document, which it may have
 * dropped entries from: [mergeRack] is the write path.
 */
fun parseRack(value: JsonElement?): List<RackEntry> = (value as? JsonArray)?.mapNotNull(::readEntry).orEmpty()

/** A number as the web writes it: `20`, not `20.0`, so a document this client saves reads the same. */
private fun jsonNumber(value: Double): JsonPrimitive =
    if (value == floor(value) &&
        abs(value) < 9.007199254740992E15
    ) {
        JsonPrimitive(value.toLong())
    } else {
        JsonPrimitive(value)
    }

private fun jsonNumberOrNull(value: Double?): JsonElement = value?.let(::jsonNumber) ?: JsonNull

private fun numberArray(values: List<Double>) = JsonArray(values.map(::jsonNumber))

/** The entry in its own wire form, every modelled field present, as the web's read path returns it. */
fun encodeRackEntry(entry: RackEntry): JsonObject {
    val native = entry is NativeRackEntry
    val name = { key: String -> if (native) key else "${key}Kg" }
    val fields =
        linkedMapOf<String, JsonElement>(
            "kind" to JsonPrimitive(entry.kind),
            "mode" to JsonPrimitive(entry.mode.name),
        )
    if (native) fields["unit"] = JsonPrimitive(entry.unit.label)
    fields[name("base")] = jsonNumber(entry.base)
    fields["implementCount"] = JsonPrimitive(entry.implementCount)
    fields[name("step")] = jsonNumberOrNull(entry.step)
    fields[name("min")] = jsonNumberOrNull(entry.min)
    fields[name("max")] = jsonNumberOrNull(entry.max)
    fields["plates"] = JsonArray(entry.plates.map { encodePlate(it, native) })
    fields["additions"] = numberArray(entry.additions)
    fields["exclusions"] = numberArray(entry.exclusions)
    return JsonObject(fields)
}

private fun encodePlate(
    plate: RackPlate,
    native: Boolean,
) = JsonObject(
    mapOf((if (native) "size" else "sizeKg") to jsonNumber(plate.size), "count" to JsonPrimitive(plate.count)),
)

/** The edited entry over its stored copy; fields and plate fields this client does not model survive. */
private fun overStored(
    storedRaw: JsonObject?,
    edited: RackEntry,
): JsonObject {
    // A stored copy in the other wire form is replaced, never merged: that would mix `baseKg` with `unit`.
    val stored = storedRaw?.takeIf { it.has("unit") == (edited is NativeRackEntry) }
    val storedPlates = mutableMapOf<Double, JsonObject>()
    stored?.plateRecords()?.forEach { plate ->
        val size = (if (plate.has("size")) plate["size"] else plate["sizeKg"]).number()
        if (size != null) storedPlates.putIfAbsent(size, plate)
    }
    val encoded = encodeRackEntry(edited)
    val plates =
        edited.plates.zip(encoded.getValue("plates").jsonArray) { plate, json ->
            JsonObject(storedPlates[plate.size].orEmpty() + json.jsonObject)
        }
    return JsonObject(stored.orEmpty() + encoded + ("plates" to JsonArray(plates)))
}

/**
 * The document to write after the rack editor changed [edited] (the entries [parseRack] returned,
 * edited). Entries match their stored copy by (kind, effective unit), plates by size. Everything the
 * editor did not model survives: unmodelled fields of an edited entry and its plates are kept from
 * the stored copy, and stored entries [parseRack] cannot read are appended after the edited ones. A
 * legacy entry the user removed is gone.
 *
 * Removal of a native entry is never inferred from omission: a modelled native entry the edit lacks
 * is kept as stored unless its identity is in [removed], and an identity the edit still carries wins
 * over its removal. An identity stored more than once is ambiguous: every stored copy is kept
 * untouched and edits to that identity are not applied.
 */
fun mergeRack(
    stored: JsonElement?,
    edited: List<RackEntry>,
    removed: Collection<String> = emptyList(),
): List<JsonElement> {
    val items = (stored as? JsonArray).orEmpty().map { it to readEntry(it) }
    val counts = items.mapNotNull { it.second?.let(::identityOf) }.groupingBy { it }.eachCount()
    val ambiguous = { id: String -> (counts[id] ?: 0) > 1 }
    val storedById = mutableMapOf<String, JsonObject>()
    items.forEach { (raw, parsed) -> if (parsed != null) storedById.putIfAbsent(identityOf(parsed), raw as JsonObject) }

    val editedIds = mutableSetOf<String>()
    val out = mutableListOf<JsonElement>()
    for (entry in edited) {
        val id = identityOf(entry)
        if (ambiguous(id)) continue
        out += overStored(if (id in editedIds) null else storedById[id], entry)
        editedIds += id
    }
    for ((raw, parsed) in items) {
        val keep =
            parsed == null ||
                ambiguous(identityOf(parsed)) ||
                (parsed is NativeRackEntry && identityOf(parsed) !in editedIds && identityOf(parsed) !in removed)
        if (keep) out += raw
    }
    return out
}

/**
 * The kinds of entries [parseRack] cannot model (malformed, or from a future client), whether or not
 * they name a unit. Selection must treat them as present, or a lone remaining entry would win the
 * single-entry fallback for a rack the user described differently.
 */
fun unreadKinds(value: JsonElement?): List<String> =
    (value as? JsonArray).orEmpty().filter { it is JsonObject && readEntry(it) == null }.map {
        (it as JsonObject)["kind"].text() ?: ""
    }
