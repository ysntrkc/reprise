package com.reprise.core.stats

import com.reprise.core.d
import com.reprise.core.decoded
import com.reprise.core.encoded
import com.reprise.core.runCases
import com.reprise.core.text
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

class ChartGeometryContractTest {
    @Test
    fun should_matchChartGeometry_when_theSharedCasesRun() {
        // Given / When / Then
        runCases(
            "chart-geometry.json",
            mapOf(
                "niceTicks" to { c -> encoded(niceTicks(c.d("min"), c.d("max"))) },
                "paddedDomain" to { c ->
                    val (low, high) = paddedDomain(c.getValue("values").decoded())
                    encoded(listOf(low, high))
                },
                "layoutChart" to { c -> c.layout().asJson() },
                "nearestIndex" to { c -> JsonPrimitive(nearestIndex(c.layout(), c.d("x"))) },
            ),
            absoluteTolerance = 1e-9,
        )
    }

    private fun JsonObject.layout(): ChartLayout {
        val points = getValue("points").decoded<List<JsonObject>>().map { ChartPoint(it.text("date"), it.d("value")) }
        val box = getValue("box").jsonObject
        val padding = box.getValue("padding").jsonObject
        val domain = this["domain"]?.decoded<List<Double>>()?.let { (low, high) -> low to high }
        return layoutChart(
            points,
            ChartBox(
                box.d("width"),
                box.d("height"),
                Padding(padding.d("top"), padding.d("right"), padding.d("bottom"), padding.d("left")),
            ),
            domain,
        )
    }

    private fun ChartLayout.asJson() =
        buildJsonObject {
            put(
                "plot",
                encoded(mapOf("left" to plot.left, "right" to plot.right, "top" to plot.top, "bottom" to plot.bottom)),
            )
            put(
                "points",
                encoded(
                    points.map { p ->
                        buildJsonObject {
                            put("date", p.date)
                            put("value", p.value)
                            put("x", p.x)
                            put("y", p.y)
                            put("index", p.index)
                        }
                    },
                ),
            )
            put("yTicks", encoded(yTicks.map { mapOf("value" to it.value, "y" to it.y) }))
            put(
                "xLabels",
                encoded(
                    xLabels.map { label ->
                        buildJsonObject {
                            put("label", label.label)
                            put("x", label.x)
                            put("anchor", label.anchor.name.lowercase())
                        }
                    },
                ),
            )
        }
}
