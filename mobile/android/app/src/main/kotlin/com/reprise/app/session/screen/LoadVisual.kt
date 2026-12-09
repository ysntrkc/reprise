package com.reprise.app.session.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reprise.core.equipment.DEFAULT_BAR_KG
import com.reprise.core.equipment.DEFAULT_PLATES
import com.reprise.core.equipment.DEFAULT_PLATES_LB
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.baseOf
import com.reprise.core.equipment.formatIn
import com.reprise.core.equipment.kgToUnit
import com.reprise.core.equipment.perEndPlates
import com.reprise.core.equipment.platesPerSide
import com.reprise.core.equipment.rackFigure
import com.reprise.core.equipment.unlimited
import com.reprise.core.jsRound
import com.reprise.core.jsString
import com.reprise.core.units.LB_PER_KG
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.toDisplay
import kotlin.math.ceil
import kotlin.math.min

/** What the plate picture says, beside the drawing. Port of the PWA's `LoadVisual` captions. */
data class BarLoad(
    val caption: String,
    val perSide: List<Double>,
    val unit: WeightUnit,
    /** Positive: plates short of the load; negative: the bar alone is heavier. */
    val remainder: Double,
)

/** The bar and what goes on each side, from the described rack or the standard tray. */
fun barLoad(
    weightKg: Double,
    equipment: String,
    rack: RackEntry?,
): BarLoad {
    // A BARBELL rack describes the Olympic bar, never an EZ bar's; an EZ curl keeps the 10 kg
    // assumption and borrows only a kg rack's plates.
    val ez = equipment == "e-z curl bar"
    val barRack = rack?.takeIf { it.kind == "BARBELL" && !(ez && it.unit == WeightUnit.LB) }
    val rackUnit = barRack?.unit ?: WeightUnit.KG
    // shortcut: EZ bars vary from 7–12 kg; replace the 10 kg assumption when EZ_BAR rack support lands.
    val bar =
        when {
            ez -> 10.0
            barRack != null && baseOf(barRack) > 0 -> baseOf(barRack)
            rackUnit == WeightUnit.LB -> 45.0
            else -> DEFAULT_BAR_KG
        }
    val available =
        if (barRack != null && barRack.plates.isNotEmpty()) {
            perEndPlates(barRack)
        } else {
            unlimited(if (rackUnit == WeightUnit.LB) DEFAULT_PLATES_LB else DEFAULT_PLATES)
        }
    val result = platesPerSide(kgToUnit(weightKg, rackUnit), bar, available)
    val sides = if (result.perSide.isEmpty()) "none" else result.perSide.joinToString(" · ") { jsString(it) }
    return BarLoad("${formatIn(bar, rackUnit)} bar · per side $sides", result.perSide, rackUnit, result.remainderKg)
}

/** The illustrative 5 kg stack: how many plates, and where the pin goes. */
fun stackOf(weightKg: Double): Pair<Int, Int> {
    // shortcut: stacks are illustrative 5 kg plates; replace when described stack rack kinds land.
    val count = maxOf(12, ceil(weightKg / 5).toInt() + 2)
    return count to jsRound(weightKg / 5).toInt()
}

@Composable
private fun Big(text: String) = Text(text, style = MaterialTheme.typography.displayMedium, fontSize = 56.sp)

@Composable
private fun Caption(
    text: String,
    warn: Boolean = false,
) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The live set's load: the bar and plates, dumbbells, the stack, bodyweight, or the figure alone. */
@Composable
fun LoadVisual(
    equipment: String?,
    weightKg: Double?,
    bodyweight: Boolean,
    rack: RackEntry?,
    rackOff: Boolean,
    unit: WeightUnit,
    perSide: Boolean,
) {
    if (weightKg == null) return Big("—")
    val figure = formatWeight(weightKg, unit, signed = bodyweight)
    val big = @Composable {
        Big(figure)
        rackFigure(weightKg, rack, unit)?.let { Caption(it) }
    }
    val drawn = Modifier.semantics { hideFromAccessibility() }
    when {
        equipment == "body only" || equipment == "bodyweight" -> {
            Text(
                if (weightKg >
                    0
                ) {
                    "${formatWeight(weightKg, unit, signed = true)} · added to bodyweight"
                } else {
                    "Bodyweight"
                },
                style = MaterialTheme.typography.headlineMedium,
            )
        }

        (equipment == "barbell" || equipment == "e-z curl bar") && !rackOff -> {
            val load = barLoad(weightKg, equipment, rack)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                big()
                Bar(load, drawn)
                Caption(load.caption)
                if (load.remainder >
                    0
                ) {
                    Caption("${formatIn(load.remainder, load.unit)} short of the logged load.", warn = true)
                }
                if (load.remainder < 0) Caption("The bar alone is heavier than the logged load.", warn = true)
            }
        }

        equipment == "dumbbell" -> {
            val handKg = if (perSide) weightKg else weightKg / 2
            val hand = formatWeight(handKg, unit)
            val caption =
                if (perSide) {
                    "$hand · each hand · ${formatWeight(weightKg * 2, unit)} total"
                } else {
                    "${formatWeight(weightKg, unit)} total · $hand each hand"
                }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                big()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    modifier = drawn.align(Alignment.CenterHorizontally),
                ) {
                    repeat(2) { Dumbbell(jsString(toDisplay(handKg, unit))) }
                }
                Caption(caption)
            }
        }

        equipment == "machine" || equipment == "cable" -> {
            val (count, pin) = stackOf(weightKg)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                big()
                Stack(count, pin, drawn.align(Alignment.CenterHorizontally))
                Caption("pin at plate $pin of $count · ${formatWeight(5.0, unit)} plates")
            }
        }

        else -> {
            Column { big() }
        }
    }
}

@Composable
private fun Bar(
    load: BarLoad,
    modifier: Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth().heightIn(min = 96.dp),
    ) {
        Box(Modifier.weight(1f).height(8.dp).background(ink))
        Box(Modifier.width(8.dp).height(32.dp).background(ink))
        load.perSide.forEach { mass ->
            val kg = if (load.unit == WeightUnit.LB) mass / LB_PER_KG else mass
            Box(
                Modifier
                    .width(min(22.0, 10 + kg * 0.5).dp)
                    .height(min(92.0, 30 + kg * 3).dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)),
            )
        }
        Box(Modifier.weight(1f).height(10.dp).background(ink))
    }
}

@Composable
private fun Dumbbell(weight: String) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp, 64.dp).background(ink))
        Box(
            Modifier
                .heightIn(min = 24.dp)
                .background(ink)
                .padding(horizontal = 4.dp)
                .widthIn(min = 44.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(weight, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.surface)
        }
        Box(Modifier.size(24.dp, 64.dp).background(ink))
    }
}

@Composable
private fun Stack(
    count: Int,
    pin: Int,
    modifier: Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = modifier.width(96.dp)) {
        repeat(count) { index ->
            Box(Modifier.fillMaxWidth().height(8.dp).background(ink)) {
                if (index + 1 == pin) {
                    Box(
                        Modifier
                            .padding(start = 12.dp)
                            .size(12.dp, 8.dp)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.onSurface),
                    )
                }
            }
        }
    }
}
