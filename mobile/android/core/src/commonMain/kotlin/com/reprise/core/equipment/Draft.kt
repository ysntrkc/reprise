package com.reprise.core.equipment

import com.reprise.core.jsString
import com.reprise.core.units.WeightUnit

/*
 * New rack entries and the editor's checks. Port of `web/src/features/equipment/draft.ts`.
 */

/** US plate sizes offered on a new pound barbell; counts start at 0 so a preset never claims ownership. */
private val LB_BARBELL_PLATES = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5)

/**
 * A brand-new entry for the rack editor. Kilograms keep the legacy wire form, which older clients can
 * still read; pounds are native. A pound loadable handle has no preset: its weight is required.
 */
fun newEntryFor(
    kind: String,
    unit: WeightUnit,
): RackEntry {
    val implementCount = implementCountFor(kind) ?: 1
    if (unit ==
        WeightUnit.KG
    ) {
        return LegacyRackEntry(kind, RackMode.PLENTIFUL, base = 0.0, implementCount = implementCount)
    }
    val native = NativeRackEntry(kind, RackMode.PLENTIFUL, unit, base = 0.0, implementCount = implementCount)
    return when (kind) {
        "BARBELL" -> {
            native.copy(
                mode = RackMode.COUNT,
                base = 45.0,
                plates = LB_BARBELL_PLATES.map { RackPlate(it, 0) },
            )
        }

        "FIXED_DUMBBELL" -> {
            native.copy(mode = RackMode.RANGE, step = 5.0)
        }

        "LOADABLE_DUMBBELL" -> {
            native.copy(mode = RackMode.COUNT)
        }

        else -> {
            native
        }
    }
}

enum class EntryField { BASE, STEP, MIN, MAX, PLATES }

private const val LOAD_GRID = "Pound loads go in 0.1 lb steps."
private const val PLATE_GRID = "Pound plate sizes go in 0.05 lb steps."

private fun loadError(
    value: Double?,
    lb: Boolean,
    positive: Boolean = false,
): String? =
    when {
        value == null -> null
        value > MAX_NATIVE_NUMBER -> "Use ${jsString(MAX_NATIVE_NUMBER)} or less."
        positive && value <= 0 -> "Use more than 0."
        !positive && value < 0 -> "Use 0 or more."
        lb && !onGrid(value, 10) -> LOAD_GRID
        else -> null
    }

private fun plateError(entry: NativeRackEntry): String? {
    val plates = entry.plates
    if (plates.size > MAX_NATIVE_PLATE_SIZES) return "At most $MAX_NATIVE_PLATE_SIZES plate sizes."
    if (plates.any { it.count !in 0..MAX_PLATE_COUNT }) return "Counts go from 0 to 100."
    if (plates.map { it.size }.distinct().size != plates.size) return "Each plate size once."
    return plates.firstNotNullOfOrNull {
        loadError(it.size, lb = false, positive = true)
            ?: PLATE_GRID.takeIf { _ -> entry.unit == WeightUnit.LB && !onGrid(it.size, 5) }
    }
}

/**
 * What the read path would refuse, found before the entry is queued rather than by dropping it on the
 * next read. Native entries only: legacy entries keep their existing limits.
 */
fun validateEntry(entry: RackEntry): Map<EntryField, String> {
    if (entry !is NativeRackEntry) return emptyMap()
    val lb = entry.unit == WeightUnit.LB
    val found =
        linkedMapOf(
            EntryField.BASE to loadError(entry.base, lb),
            EntryField.STEP to loadError(entry.step, lb, positive = true),
            EntryField.MIN to loadError(entry.min, lb),
            EntryField.MAX to loadError(entry.max, lb, positive = true),
            EntryField.PLATES to plateError(entry),
        )
    if (entry.kind == "LOADABLE_DUMBBELL" && entry.mode != RackMode.RANGE && entry.base <= 0) {
        found[EntryField.BASE] = found[EntryField.BASE] ?: "Enter the handle weight."
    }
    return found.filterValues { it != null }.mapValues { it.value!! }
}
