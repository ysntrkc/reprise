package com.reprise.core.units

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals

class UnitsTest {
    private fun JsonObject.d(key: String) = getValue(key).jsonPrimitive.double

    private fun JsonObject.unit() = WeightUnit.of(getValue("unit").jsonPrimitive.content)

    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "toDisplay" to { c -> JsonPrimitive(toDisplay(c.d("kg"), c.unit())) },
            "fromDisplay" to { c -> JsonPrimitive(fromDisplay(c.d("value"), c.unit())) },
            "roundTrip" to { c -> JsonPrimitive(toDisplay(fromDisplay(c.d("lb"), WeightUnit.LB), WeightUnit.LB)) },
            "fromLbHundredths" to { c -> JsonPrimitive(fromLbHundredths(c.d("hundredths"))) },
            "formatWeight" to
                { c -> JsonPrimitive(formatWeight(c.d("kg"), c.unit(), c.getValue("signed").jsonPrimitive.boolean)) },
            "formatTonnage" to { c -> JsonPrimitive(formatTonnage(c.d("kg"), c.unit())) },
            "formatWeightError" to { c -> JsonPrimitive(formatWeightError(c.s("message"), c.unit())) },
            "storableKg" to { c -> JsonPrimitive(storableKg(c.d("kg"))) },
            "inSessionDomain" to { c -> JsonPrimitive(inSessionDomain(c.d("kg"))) },
        )

    @Test
    fun should_convertRoundAndFormatAsTheWebDoes_when_theSharedCasesRun() {
        val document = contractDocument("units.json")
        assertEquals(run.keys, document.keys, "every case group has a runner")
        document.forEach { (key, cases) ->
            cases.jsonArray.map { it.jsonObject }.forEach { case ->
                // Given / When / Then
                val name = "$key: ${case.s("name")}"
                assertJsonEquals(case.getValue("expected"), run.getValue(key)(case), name)
            }
        }
    }

    @Test
    fun should_roundTripEveryTenthPound_when_withinTheStorageRange() {
        // Given: every tenth of a pound a session weight can hold
        val bound = floor(SESSION_LIMIT_LB * 10).toInt()

        // When
        val failures =
            (-bound..bound).map { it / 10.0 }.filter {
                toDisplay(fromDisplay(it, WeightUnit.LB), WeightUnit.LB) !=
                    it
            }

        // Then
        assertEquals(emptyList(), failures)
    }

    private companion object {
        const val SESSION_LIMIT_LB = 9999.99 * LB_PER_KG
    }
}
