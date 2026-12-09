package com.reprise.core.equipment

import com.reprise.core.units.WeightUnit
import com.reprise.core.units.inSessionDomain

/*
 * Permanent rack corrections made from a session: "never here" and "also here". Port of the pure part
 * of `web/src/features/equipment/corrections.ts`; "missing today" is per-device state and lives in the
 * app. Nothing passed in is changed. These return entries only: persisting them, and marking the
 * place described, is the caller's write.
 */

private enum class Correction { ADDITIONS, EXCLUSIONS }

private fun RackEntry.values(field: Correction) = if (field == Correction.ADDITIONS) additions else exclusions

private fun RackEntry.with(
    field: Correction,
    values: List<Double>,
): RackEntry =
    when (this) {
        is LegacyRackEntry -> if (field == Correction.ADDITIONS) copy(additions = values) else copy(exclusions = values)
        is NativeRackEntry -> if (field == Correction.ADDITIONS) copy(additions = values) else copy(exclusions = values)
    }

/**
 * [entries] with [value] (in the entry's own unit) added to [field] of the ONE entry identified by
 * (kind, unit). Refuses, returning the input, when the choice would be a guess: an unreadable entry of
 * the kind exists, the identity is held by more than one entry, or the kind is described only in
 * another unit. A place that describes no entry of the kind gets a kilogram Plentiful entry carrying
 * only the correction; a pound rack is never invented from the account unit.
 */
private fun apply(
    entries: List<RackEntry>,
    kind: String,
    unit: WeightUnit,
    value: Double,
    field: Correction,
    unread: List<String>,
): List<RackEntry> {
    if (kind in unread) return entries
    val same = entries.filter { it.kind == kind }
    if (same.isEmpty()) {
        if (unit != WeightUnit.KG) return entries
        return entries +
            LegacyRackEntry(kind, RackMode.PLENTIFUL, base = 0.0, implementCount = 1).with(field, listOf(value))
    }
    val target = same.filter { identityOf(it) == "$kind|${unit.label}" }.singleOrNull() ?: return entries
    if (value in target.values(field)) return entries
    return entries.map { if (it === target) it.with(field, it.values(field) + value) else it }
}

private fun nativeValueOk(
    value: Double,
    unit: WeightUnit,
): Boolean = value.isFinite() && value > 0 && value <= MAX_NATIVE_NUMBER && (unit == WeightUnit.KG || onGrid(value, 10))

/** A correction stated in the entry's own unit (a rung the user typed or picked there). */
private fun nativeCorrection(
    entries: List<RackEntry>,
    kind: String,
    unit: WeightUnit,
    value: Double,
    field: Correction,
    unread: List<String>,
): List<RackEntry> = if (nativeValueOk(value, unit)) apply(entries, kind, unit, value, field, unread) else entries

fun withNativeExclusion(
    entries: List<RackEntry>,
    kind: String,
    unit: WeightUnit,
    value: Double,
    unread: List<String> = emptyList(),
): List<RackEntry> = nativeCorrection(entries, kind, unit, value, Correction.EXCLUSIONS, unread)

fun withNativeAddition(
    entries: List<RackEntry>,
    kind: String,
    unit: WeightUnit,
    value: Double,
    unread: List<String> = emptyList(),
): List<RackEntry> = nativeCorrection(entries, kind, unit, value, Correction.ADDITIONS, unread)

/**
 * A stored session load (kg) corrected on the (kind, unit) entry. A legacy entry takes the kilograms
 * as they are. A native entry takes the exact rung the load came from, and a load that is no rung, or
 * cannot be stored, is refused rather than rounded into different hardware.
 */
private fun withCorrection(
    entries: List<RackEntry>,
    kind: String,
    weightKg: Double,
    field: Correction,
    unit: WeightUnit,
    unread: List<String>,
): List<RackEntry> {
    val hit = entries.firstOrNull { it.kind == kind && identityOf(it) == "$kind|${unit.label}" }
    if (hit !is NativeRackEntry) return apply(entries, kind, unit, weightKg, field, unread)
    if (!inSessionDomain(weightKg)) return entries
    val value = kgToUnit(weightKg, unit)
    if (storableKgIn(value, unit) != weightKg) return entries
    return nativeCorrection(entries, kind, unit, value, field, unread)
}

fun withExclusion(
    entries: List<RackEntry>,
    kind: String,
    weightKg: Double,
    unit: WeightUnit = WeightUnit.KG,
    unread: List<String> = emptyList(),
): List<RackEntry> = withCorrection(entries, kind, weightKg, Correction.EXCLUSIONS, unit, unread)

fun withAddition(
    entries: List<RackEntry>,
    kind: String,
    weightKg: Double,
    unit: WeightUnit = WeightUnit.KG,
    unread: List<String> = emptyList(),
): List<RackEntry> = withCorrection(entries, kind, weightKg, Correction.ADDITIONS, unit, unread)
