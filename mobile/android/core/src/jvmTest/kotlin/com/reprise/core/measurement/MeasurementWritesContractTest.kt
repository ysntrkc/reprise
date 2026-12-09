package com.reprise.core.measurement

import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test

class MeasurementWritesContractTest {
    @Test
    fun should_matchTheWebDraftRules_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "measurement-writes.json",
            mapOf(
                "measurementFields" to { c -> fields(c.unit()) },
                "measurementDraftSchema" to ::validate,
                "measurementDraftFromControls" to ::readControls,
                "typedOverExisting" to { c ->
                    val dirty = c.obj("dirty").filterValues { it.jsonPrimitive.boolean }.keys
                    typedOverExisting(c.obj("existing").draft(), c.obj("typed").draft(), dirty).asJson()
                },
                "keptWeightKg" to { c ->
                    JsonPrimitive(keptWeightKg(c.textOrNull("keptKg")?.toDouble(), c.unit(), c.textOrNull("typed")))
                },
            ),
        )
    }

    private fun fields(unit: WeightUnit) =
        JsonArray(
            MeasurementField.entries.map { field ->
                buildJsonObject {
                    put("key", field.key)
                    put("label", field.label)
                    put("unit", field.displayUnit(unit))
                    put("step", field.displayStep(unit))
                    put("min", field.displayMin(unit))
                    put("max", field.displayMax(unit))
                }
            },
        )

    private fun validate(case: JsonObject): JsonObject {
        val draft = case.obj("draft").draft()
        val errors = measurementDraftSchema(draft, case.text("today"), case.unit())
        return if (errors.isEmpty()) {
            JsonObject(mapOf("draft" to draft.asJson()))
        } else {
            JsonObject(mapOf("errors" to encoded(errors)))
        }
    }

    private fun readControls(case: JsonObject): JsonObject {
        val controls = case.obj("controls")
        val texts = controls.obj("values")
        val values =
            MeasurementField.entries
                .mapNotNull { field -> texts.textOrNull(field.key)?.let { field to it } }
                .toMap()
        return measurementDraftFromControls(
            controls.text("measuredOn"),
            values,
            controls.text("note"),
            case.unit(),
        ).asJson()
    }

    private fun JsonObject.unit() = WeightUnit.of(text("unit"))

    private fun JsonObject.obj(key: String) = getValue(key).jsonObject

    private fun JsonObject.draft() =
        MeasurementDraft(
            measuredOn = text("measuredOn"),
            values =
                MeasurementField.entries
                    .mapNotNull { field -> get(field.key)?.jsonPrimitive?.double?.let { field to it } }
                    .toMap(),
            note = textOrNull("note"),
        )

    private fun MeasurementDraft.asJson() =
        buildJsonObject {
            put("measuredOn", measuredOn)
            values.forEach { (field, value) -> put(field.key, value) }
            note?.let { put("note", it) }
        }
}
