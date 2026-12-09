package com.reprise.core.progression

import com.reprise.core.contractDocument
import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.equipment.parseRack
import com.reprise.core.rows
import com.reprise.core.runCases
import com.reprise.core.text
import com.reprise.core.textOrNull
import com.reprise.core.texts
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class ProgressionContractTest {
    private companion object {
        /** Every [Reason] the app can show. */
        const val REASON_CODES = 15
    }

    private fun JsonObject.entries(key: String = "entries"): List<HistoryEntry> = getValue(key).decoded()

    private fun JsonObject.entry(): HistoryEntry = getValue("entry").decoded()

    private fun JsonObject.rule() = Rule.valueOf(text("rule"))

    private fun JsonObject.unit() = WeightUnit.of(text("unit"))

    private fun JsonObject.input(): StepInput {
        val i = getValue("input").jsonObject
        val place =
            (i["place"] as? JsonObject)?.let { p ->
                val rack = (p["rack"] as? JsonArray)?.let(::parseRack)
                StepPlace(p.text("id"), p.text("name"), rack, p.texts("unreadKinds"))
            }
        return StepInput(
            baseKg = i.d("baseKg"),
            bodyweight = i.getValue("bodyweight").jsonPrimitive.boolean,
            perSide = i.getValue("perSide").jsonPrimitive.boolean,
            equipment = i.textOrNull("equipment"),
            unit = i.unit(),
            place = place,
            exerciseId = i.text("exerciseId"),
            sessions = i.rows(),
        )
    }

    private fun JsonObject.context(): PrescriptionContext {
        val c = getValue("context").jsonObject
        return PrescriptionContext(
            routineId = c.text("routineId"),
            routineEntries = c.getValue("routineEntries").jsonArray.map { it.jsonObject },
            placeId = c.textOrNull("placeId"),
            sessions = c.rows(),
            places = c.rows("places"),
            exercises = c.rows("exercises"),
            unit = c.unit(),
        )
    }

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "historyFor" to { c -> encoded(historyFor(c.rows(), c.text("routineId"), c.text("exerciseId"))) },
            "baseWeight" to { c -> encoded(baseWeight(c.entries())) },
            "missStreak" to { c -> JsonPrimitive(missStreak(c.rule(), c.entries(), c.d("baseKg"))) },
            "pyramidMissStreak" to
                { c -> JsonPrimitive(pyramidMissStreak(c.entries(), c.getValue("baseWeightsKg").decoded())) },
            "sessionsBefore" to
                { c ->
                    val before = sessionsBefore(c.rows(), c.text("performedOn"), c.textOrNull("id"))
                    JsonArray(before.map { JsonPrimitive(it.id) })
                },
            "judge" to { c -> encoded(judge(c.rule(), c.entry())) },
            "judgePyramid" to { c -> encoded(judgePyramid(c.entry())) },
            "ruleFor" to { c -> encoded(ruleFor(c.getValue("entry").jsonObject)) },
            "stepUp" to { c -> encoded(stepUp(c.input())) },
            "stepDown" to { c -> encoded(stepDown(c.input())) },
            "stepDownOne" to { c -> encoded(stepDownOne(c.input())) },
            "prescribe" to { c -> encoded(prescribe(c.getValue("entry").jsonObject, c.context())) },
            "formatReason" to { c -> JsonPrimitive(formatReason(c.getValue("reason").decoded<Reason>(), c.unit())) },
            "formatStepSource" to { c -> JsonPrimitive(formatStepSource(c.getValue("source").decoded<StepSource>())) },
        )

    @Test
    fun should_judgeStepAndPrescribeAsTheWebDoes_when_theSharedCasesRun() {
        runCases("progression.json", run)
    }

    @Test
    fun should_coverEveryReason_when_theCasesArePrescribed() {
        // Given
        val prescribed = contractDocument("progression.json").getValue("prescribe").jsonArray

        // When
        val codes =
            prescribed.map {
                val expected = it.jsonObject.getValue("expected").jsonObject
                expected
                    .getValue("reason")
                    .jsonObject
                    .getValue("code")
                    .jsonPrimitive.content
            }

        // Then: every reason the app can show is reached by at least one shared case
        assertEquals(REASON_CODES, codes.toSet().size, "reason codes reached: ${codes.toSet()}")
    }
}
