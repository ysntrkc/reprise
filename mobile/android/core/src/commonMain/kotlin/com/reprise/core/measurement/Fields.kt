@file:Suppress("ktlint:standard:filename")

package com.reprise.core.measurement

import com.reprise.core.units.WeightUnit
import com.reprise.core.units.toDisplay

/** Canonical field metadata from the web's measurement/fields.ts. */
enum class MeasurementField(
    val key: String,
    val label: String,
    val unit: String,
    val step: Double,
    val min: Double,
    val max: Double,
) {
    WEIGHT("weightKg", "Weight", "kg", 0.01, 20.0, 500.0),
    BODY_FAT("bodyFatPercent", "Body fat", "%", 0.1, 1.0, 75.0),
    WAIST("waistCm", "Waist", "cm", 0.1, 10.0, 300.0),
    CHEST("chestCm", "Chest", "cm", 0.1, 10.0, 300.0),
    HIP("hipCm", "Hip", "cm", 0.1, 10.0, 300.0),
    ARM("armCm", "Arm", "cm", 0.1, 10.0, 300.0),
    THIGH("thighCm", "Thigh", "cm", 0.1, 10.0, 300.0),
    NECK("neckCm", "Neck", "cm", 0.1, 10.0, 300.0),
    ;

    fun displayUnit(weightUnit: WeightUnit): String = if (this == WEIGHT) weightUnit.label else unit

    fun displayStep(weightUnit: WeightUnit): Double = if (this == WEIGHT && weightUnit == WeightUnit.LB) 0.1 else step

    fun displayMin(weightUnit: WeightUnit): Double = if (this == WEIGHT) toDisplay(min, weightUnit) else min

    fun displayMax(weightUnit: WeightUnit): Double = if (this == WEIGHT) toDisplay(max, weightUnit) else max
}
