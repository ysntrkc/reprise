package com.reprise.core.units

import com.reprise.core.jsFixed
import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.session.SESSION_WEIGHT_LIMIT_KG
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * Units convert on screen only: every stored, synced or exported weight is kilograms. Port of
 * `web/src/features/units/units.ts` and `web/src/features/equipment/storable.ts`.
 */
@Serializable
enum class WeightUnit(
    val label: String,
) {
    @SerialName("kg")
    KG("kg"),

    @SerialName("lb")
    LB("lb"),
    ;

    companion object {
        fun of(label: String): WeightUnit = entries.first { it.label == label }
    }
}

const val LB_PER_KG = 2.20462262

fun toDisplay(
    kg: Double,
    unit: WeightUnit,
): Double = if (unit == WeightUnit.KG) kg else jsRound(kg * LB_PER_KG * 10) / 10

/** A typed weight as the kilograms stored: rounded once to 10 g before [storableKg] can double-round it. */
fun fromDisplay(
    value: Double,
    unit: WeightUnit,
): Double = if (unit == WeightUnit.KG) value else storableKg(jsRound(value / LB_PER_KG * 100) / 100)

/** A complete load in hundredths of a pound as kilograms, converted and rounded to a hundredth once. */
fun fromLbHundredths(hundredths: Double): Double = storableKg(jsRound(hundredths / LB_PER_KG) / 100)

fun formatWeight(
    kg: Double,
    unit: WeightUnit,
    signed: Boolean = false,
): String = "${if (signed && kg > 0) "+" else ""}${jsString(toDisplay(kg, unit))} ${unit.label}"

fun formatTonnage(
    kg: Double,
    unit: WeightUnit,
): String = if (unit == WeightUnit.KG) "${jsFixed(kg / 1000, 1)} t" else "${jsFixed(kg * LB_PER_KG / 1000, 1)}k lb"

private val KG_FIGURE = Regex("(-?\\d+(?:\\.\\d+)?) kg\\b")

/** Validation stays in kilograms; only its user-facing bounds change units. */
fun formatWeightError(
    message: String,
    unit: WeightUnit,
): String = KG_FIGURE.replace(message) { formatWeight(it.groupValues[1].toDouble(), unit) }

/**
 * The nearest load `weight_kg` (numeric(6,2)) stores exactly, through integer grams so float
 * arithmetic never decides the rounding. Only generated loads pass through here; a typed weight is
 * validated, never rounded.
 */
fun storableKg(kg: Double): Double = jsRound(jsRound(kg * 1000) / 10) / 100

/** True when the load, as stored, fits the session's weight column. For generated writes only. */
fun inSessionDomain(kg: Double): Boolean = abs(storableKg(kg)) <= SESSION_WEIGHT_LIMIT_KG
