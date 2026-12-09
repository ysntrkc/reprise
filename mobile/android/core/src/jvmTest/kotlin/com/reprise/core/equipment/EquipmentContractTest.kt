package com.reprise.core.equipment

import com.reprise.core.assertJsonEquals
import com.reprise.core.contractDocument
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class EquipmentContractTest {
    private fun JsonObject.d(key: String) = getValue(key).jsonPrimitive.double

    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content

    private fun JsonObject.unit(key: String = "unit") = WeightUnit.of(s(key))

    private fun JsonObject.equipment() = getValue("equipment").jsonPrimitive.contentOrNull

    private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    /** Entries reach a rule only through the read path, as they do from a place's document. */
    private fun JsonObject.entries(key: String = "entries"): List<RackEntry> {
        val raw = getValue(key).jsonArray
        return parseRack(raw).also { assertEquals(raw.size, it.size, "every $key entry reads") }
    }

    private fun JsonObject.entry(key: String = "entry"): RackEntry =
        parseRack(JsonArray(listOf(getValue(key)))).single()

    /** A plate with no `count` is unlimited: JSON has no Infinity. */
    private fun JsonObject.available() =
        getValue("available").jsonArray.map { it.jsonObject }.map {
            Plate(it.d("sizeKg"), it["count"]?.jsonPrimitive?.int ?: UNLIMITED)
        }

    private fun numbers(values: List<Double>) = JsonArray(values.map { JsonPrimitive(it) })

    private fun plates(values: List<Plate>) =
        JsonArray(
            values.map {
                buildJsonObject {
                    put("sizeKg", it.sizeKg)
                    put("count", it.count)
                }
            },
        )

    private fun JsonElement?.orNull(): JsonElement = this ?: JsonNull

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf<String, (JsonObject) -> JsonElement>(
            "parseRack" to { c -> JsonArray(parseRack(c["value"]).map(::encodeRackEntry)) },
            "mergeRack" to
                { c -> JsonArray(mergeRack(c["stored"], c.entries("edited"), c.strings("removed"))) },
            "unreadKinds" to { c -> JsonArray(unreadKinds(c["value"]).map(::JsonPrimitive)) },
            "onGrid" to { c -> JsonPrimitive(onGrid(c.d("value"), c.getValue("stepHundredths").jsonPrimitive.int)) },
            "selectEntry" to
                { c -> selectEntry(c.entries(), c.equipment(), c.strings("unread"))?.let(::encodeRackEntry).orNull() },
            "ambiguousKind" to
                { c -> JsonPrimitive(ambiguousKind(c.entries(), c.equipment(), c.strings("unread"))) },
            "kindName" to { c -> JsonPrimitive(kindName(c.s("kind"))) },
            "pairName" to { c -> JsonPrimitive(pairName(c.s("kind"))) },
            "implementCountFor" to { c -> JsonPrimitive(implementCountFor(c.s("kind"))) },
            "rackKindsFor" to
                { c -> rackKindsFor(c.equipment())?.let { k -> JsonArray(k.map(::JsonPrimitive)) }.orNull() },
            "ladder" to { c -> numbers(ladderFor(c.entry(), c.d("ceilingKg"))) },
            "plates" to { c ->
                val result = platesPerSide(c.d("targetKg"), c.d("barKg"), c.available())
                buildJsonObject {
                    put("perSide", numbers(result.perSide))
                    put("remainderKg", result.remainderKg)
                }
            },
            "kgToUnit" to { c -> JsonPrimitive(kgToUnit(c.d("kg"), c.unit())) },
            "storableKgIn" to { c -> JsonPrimitive(storableKgIn(c.d("value"), c.unit())) },
            "formatIn" to { c -> JsonPrimitive(formatIn(c.d("value"), c.unit())) },
            "rackFigure" to { c ->
                val rack = if (c.getValue("rack") is JsonNull) null else c.entry("rack")
                JsonPrimitive(rackFigure(c.d("kg"), rack, c.unit("accountUnit")))
            },
            "perEndPlates" to { c -> plates(perEndPlates(c.entry())) },
            "perEndInventory" to { c -> plates(perEndInventory(c.entry() as LegacyRackEntry)) },
            "kgOfSub" to { c -> JsonPrimitive(kgOfSub(c.d("sub"), c.unit())) },
            "toSub" to { c -> JsonPrimitive(toSub(c.d("value"), c.unit())) },
            "baseOf" to { c -> JsonPrimitive(baseOf(c.entry())) },
        ) + useRules()

    private fun JsonElement.doubles() = jsonArray.map { it.jsonPrimitive.double }

    private fun JsonElement.doubleOrNull() = (this as? JsonPrimitive)?.takeUnless { it is JsonNull }?.double

    private fun pair(range: Pair<Double, Double>?) = range?.let { numbers(listOf(it.first, it.second)) }.orNull()

    private fun JsonObject.rows() = getValue("rows").jsonArray.map { it.jsonObject }

    private fun JsonObject.observed(): Observed? =
        (getValue("observed") as? JsonObject)?.let {
            val range = it.getValue("rangeKg").doubles()
            Observed(
                it.getValue("weights").doubles(),
                it.getValue("smallestJumpKg").doubleOrNull(),
                range[0] to range[1],
                it.getValue("sessions").jsonPrimitive.int,
            )
        }

    private fun encode(observed: Observed?) =
        observed
            ?.let {
                buildJsonObject {
                    put("weights", numbers(it.weights))
                    put("smallestJumpKg", it.smallestJumpKg)
                    put("rangeKg", pair(it.rangeKg))
                    put("sessions", it.sessions)
                }
            }.orNull()

    private fun JsonObject.key(): ExerciseKey =
        getValue("key").jsonObject.let { k ->
            k["exerciseId"]?.let { ExerciseKey.ById(it.jsonPrimitive.content) }
                ?: ExerciseKey.ByName(k.getValue("customName").jsonPrimitive.content)
        }

    private fun entryList(entries: List<RackEntry>) = JsonArray(entries.map(::encodeRackEntry))

    private fun JsonObject.optionalDouble(key: String) = this[key]?.doubleOrNull()

    private fun JsonObject.numberList(key: String) = this[key]?.doubles().orEmpty()

    /**
     * The rack editor's in-memory entry, taken as is: it holds values the read path would refuse, and
     * telling the user about them is what validation is for.
     */
    private fun JsonObject.editorEntry(): RackEntry {
        val e = getValue("entry").jsonObject
        val mode = RackMode.valueOf(e.getValue("mode").jsonPrimitive.content)
        val kind = e.getValue("kind").jsonPrimitive.content
        val implementCount = e.getValue("implementCount").jsonPrimitive.int
        val native = e["unit"] != null
        val plates =
            e["plates"]?.jsonArray.orEmpty().map { it.jsonObject }.map {
                RackPlate(
                    it.getValue(if (native) "size" else "sizeKg").jsonPrimitive.double,
                    it.getValue("count").jsonPrimitive.int,
                )
            }
        val n = { key: String -> if (native) key else "${key}Kg" }
        val base = e.getValue(n("base")).jsonPrimitive.double
        val step = e.optionalDouble(n("step"))
        val min = e.optionalDouble(n("min"))
        val max = e.optionalDouble(n("max"))
        val additions = e.numberList("additions")
        val exclusions = e.numberList("exclusions")
        return if (native) {
            NativeRackEntry(
                kind,
                mode,
                WeightUnit.of(e.getValue("unit").jsonPrimitive.content),
                base,
                implementCount,
                step,
                min,
                max,
                plates,
                additions,
                exclusions,
            )
        } else {
            LegacyRackEntry(kind, mode, base, implementCount, step, min, max, plates, additions, exclusions)
        }
    }

    private fun useRules(): Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "observeLadder" to { c -> encode(observeLadder(c.rows(), c.s("placeId"), c.key())) },
            "summariseByKind" to { c ->
                val kindOf = c.getValue("kindOf").jsonObject.mapValues { it.value.jsonPrimitive.contentOrNull }
                val summary = summariseByKind(c.rows(), c.s("placeId"), { kindOf[it] }, c.strings("kinds"))
                buildJsonObject {
                    put(
                        "kinds",
                        JsonArray(
                            summary.kinds.map {
                                buildJsonObject {
                                    put("kind", it.kind)
                                    put("smallestJumpKg", it.smallestJumpKg)
                                    put("rangeKg", pair(it.rangeKg))
                                    put("seen", it.seen)
                                }
                            },
                        ),
                    )
                    put("sessions", summary.sessions)
                }
            },
            "describeRack" to { c ->
                val description = describeRack(c.entry(), c.unit())
                buildJsonObject {
                    put("kind", description.kind)
                    put("detail", description.detail)
                    put("weights", description.weights)
                }
            },
            "chipsFor" to { c ->
                val rack = if (c.getValue("rack") is JsonNull) null else c.entry("rack")
                val chips =
                    chipsFor(
                        c.observed(),
                        rack,
                        c.getValue("currentKg").doubleOrNull(),
                        c.getValue("excludedToday").doubles(),
                    )
                JsonArray(
                    chips.map {
                        buildJsonObject {
                            put("weightKg", it.weightKg)
                            put("state", it.state.name)
                        }
                    },
                )
            },
            "withExclusion" to
                { c ->
                    entryList(withExclusion(c.entries(), c.s("kind"), c.d("weightKg"), c.unit(), c.strings("unread")))
                },
            "withAddition" to
                { c ->
                    entryList(withAddition(c.entries(), c.s("kind"), c.d("weightKg"), c.unit(), c.strings("unread")))
                },
            "withNativeExclusion" to
                { c ->
                    entryList(
                        withNativeExclusion(c.entries(), c.s("kind"), c.unit(), c.d("value"), c.strings("unread")),
                    )
                },
            "withNativeAddition" to
                { c ->
                    entryList(withNativeAddition(c.entries(), c.s("kind"), c.unit(), c.d("value"), c.strings("unread")))
                },
            "newEntryFor" to { c -> encodeRackEntry(newEntryFor(c.s("kind"), c.unit())) },
            "validateEntry" to { c ->
                JsonObject(
                    validateEntry(c.editorEntry()).entries.associate { (field, message) ->
                        field.name.lowercase() to
                            JsonPrimitive(message)
                    },
                )
            },
        )

    @Test
    fun should_readRacksBuildLaddersAndLoadPlatesAsTheWebDoes_when_theSharedCasesRun() {
        val document = contractDocument("equipment.json")
        assertEquals(document.keys, run.keys, "every case group has a runner")
        document.forEach { (key, cases) ->
            cases.jsonArray.map { it.jsonObject }.forEach { case ->
                // Given
                val name = "$key: ${case.s("name")}"

                // When
                val actual = run.getValue(key)(case)

                // Then: a ladder too long to pin whole is pinned by its size and both ends
                if ("expectedLength" in case) {
                    val ladder = actual.jsonArray
                    assertEquals(case.getValue("expectedLength").jsonPrimitive.int, ladder.size, name)
                    assertJsonEquals(case.getValue("expectedHead"), JsonArray(ladder.take(5)), name)
                    assertJsonEquals(case.getValue("expectedTail"), JsonArray(ladder.takeLast(5)), name)
                } else {
                    assertJsonEquals(case.getValue("expected"), actual, name)
                }
            }
        }
    }
}
