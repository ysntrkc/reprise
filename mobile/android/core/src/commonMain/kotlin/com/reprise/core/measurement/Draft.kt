package com.reprise.core.measurement

import com.reprise.core.exercise.jsTrim
import com.reprise.core.jsString
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.fromDisplay

data class MeasurementDraft(
    val measuredOn: String,
    val values: Map<MeasurementField, Double> = emptyMap(),
    val note: String? = null,
)

private val isoDay = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

/** Validation uses canonical units, with errors keyed by form field (or "root"). */
fun measurementDraftSchema(
    draft: MeasurementDraft,
    today: String,
    unit: WeightUnit,
): Map<String, String> =
    buildMap {
        if (!isoDay.matches(draft.measuredOn)) put("measuredOn", "Enter a calendar date")
        if (draft.measuredOn > today) put("measuredOn", "Date must not be in the future")
        for ((field, value) in draft.values) {
            val message = field.rangeError(value, unit)
            if (message != null) put(field.key, message)
        }
        if (draft.note != null && draft.note.length > 1000) put("note", "Note must be 1000 characters or fewer")
        if (draft.values.isEmpty()) put("root", "Enter at least one measured value")
    }

private fun MeasurementField.rangeError(
    value: Double,
    weightUnit: WeightUnit,
): String? =
    when {
        value.isNaN() -> "Expected number, received nan"
        value < min -> "$label must be at least ${formatBound(min, weightUnit)}"
        value > max -> "$label must be at most ${formatBound(max, weightUnit)}"
        else -> null
    }

private fun MeasurementField.formatBound(
    bound: Double,
    weightUnit: WeightUnit,
): String = if (this == MeasurementField.WEIGHT) formatWeight(bound, weightUnit) else "${jsString(bound)} $unit"

/** A missing weight edit keeps the original kg, while a typed blank clears it. */
fun keptWeightKg(
    keptKg: Double?,
    unit: WeightUnit,
    typed: String? = null,
): Double? = if (typed == null) keptKg else controlNumber(typed)?.let { fromDisplay(it, unit) }

/** Blank controls are omitted. Pass weight text only when the user actually edited it. */
fun measurementDraftFromControls(
    measuredOn: String,
    values: Map<MeasurementField, String>,
    note: String,
    unit: WeightUnit,
    keptKg: Double? = null,
): MeasurementDraft {
    val parsed =
        buildMap {
            for ((field, typed) in values) {
                if (field != MeasurementField.WEIGHT) controlNumber(typed)?.let { put(field, it) }
            }
            keptWeightKg(keptKg, unit, values[MeasurementField.WEIGHT])?.let { put(MeasurementField.WEIGHT, it) }
        }
    return MeasurementDraft(measuredOn, parsed, note.takeIf { jsTrim(it).isNotEmpty() })
}

private fun controlNumber(typed: String): Double? =
    jsTrim(typed).takeIf { it.isNotEmpty() }?.let { it.toDoubleOrNull() ?: Double.NaN }

fun typedOverExisting(
    existing: MeasurementDraft,
    typed: MeasurementDraft,
    dirty: Set<String>,
): MeasurementDraft {
    val kept = existing.values.filterKeys { it.key !in dirty }
    val edited = typed.values.filterKeys { it.key in dirty }
    return MeasurementDraft(
        measuredOn = if ("measuredOn" in dirty) typed.measuredOn else existing.measuredOn,
        values = kept + edited,
        note = if ("note" in dirty) typed.note else existing.note,
    )
}
