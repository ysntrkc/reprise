package com.reprise.core.exercise

import com.ibm.icu.text.Collator
import com.ibm.icu.util.ULocale
import com.reprise.core.MirrorRow
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.LoggingKind
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

class ExerciseRankingContractTest {
    // The web sorts names with `localeCompare`, which is ICU's root collation; the app passes Android's ICU.
    private val icu = Collator.getInstance(ULocale.ROOT)
    private val names = Comparator<String> { a, b -> icu.compare(a, b) }

    private fun JsonObject.exercises(key: String = "exercises"): List<CatalogueExercise> = getValue(key).decoded()

    private fun JsonObject.items(): List<HistoryItem> = getValue("entries").decoded()

    private fun ids(list: List<CatalogueExercise>) = JsonArray(list.map { JsonPrimitive(it.id) })

    /** The web spreads an entry's kind into each of its sets. */
    private fun flat(lastTime: LastTime?): JsonElement {
        if (lastTime == null) return JsonNull
        val sets =
            lastTime.sets.map {
                JsonObject(
                    encoded(it.set).jsonObject + ("kind" to JsonPrimitive(it.kind.name)),
                )
            }
        return JsonObject(
            mapOf(
                "performedOn" to JsonPrimitive(lastTime.performedOn),
                "placeId" to JsonPrimitive(lastTime.placeId),
                "sets" to JsonArray(sets),
            ),
        )
    }

    private val run: Map<String, (JsonObject) -> JsonElement> =
        mapOf(
            "facets" to { c -> encoded(deriveFacets(c.exercises(), names)) },
            "parseExercise" to { c ->
                val row = c.getValue("row").jsonObject
                encoded(
                    parseExercise(
                        MirrorRow(
                            row.text("id"),
                            row.getValue("data").jsonObject,
                            row.getValue("version").jsonPrimitive.int,
                        ),
                    ),
                )
            },
            "filterExercises" to
                { c -> encoded(filterExercises(c.exercises(), c.getValue("criteria").decoded(), names)) },
            "rankExercises" to
                { c -> ids(rankExercises(c.exercises(), c.text("q"), c.getValue("usage").decoded(), names)) },
            "swapSuggestions" to
                { c -> ids(swapSuggestions(c.getValue("current").decoded(), c.exercises("catalogue"), names)) },
            "recentExerciseIds" to { c ->
                encoded(recentExerciseIds(c.items(), c.getValue("limit").jsonPrimitive.int))
            },
            "exerciseUsage" to { c -> encoded(exerciseUsage(c.items())) },
            "lastTimeFor" to { c -> flat(lastTimeFor(c.items(), c.text("exerciseId"))) },
            "setLabel" to { c ->
                val set = c.getValue("set").jsonObject
                val label =
                    setLabel(
                        JsonObject(set - "kind").decoded<ExerciseSet>(),
                        LoggingKind.valueOf(set.text("kind")),
                        WeightUnit.of(c.text("unit")),
                        c.getValue("compact").jsonPrimitive.boolean,
                    )
                JsonPrimitive(label)
            },
        )

    @Test
    fun should_rankAndSuggestExercisesAsTheWebDoes_when_theSharedCasesRun() {
        runCases("exercise-ranking.json", run)
    }
}
