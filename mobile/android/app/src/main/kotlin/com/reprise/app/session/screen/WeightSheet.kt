package com.reprise.app.session.screen

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reprise.app.ui.Overline
import com.reprise.core.equipment.BAR_OPTIONS
import com.reprise.core.equipment.BAR_OPTIONS_LB
import com.reprise.core.equipment.Chip
import com.reprise.core.equipment.ChipState
import com.reprise.core.equipment.DEFAULT_BAR_KG
import com.reprise.core.equipment.DEFAULT_PLATES
import com.reprise.core.equipment.DEFAULT_PLATES_LB
import com.reprise.core.equipment.Observed
import com.reprise.core.equipment.Plate
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.UNLIMITED
import com.reprise.core.equipment.baseOf
import com.reprise.core.equipment.chipsFor
import com.reprise.core.equipment.formatIn
import com.reprise.core.equipment.kgToUnit
import com.reprise.core.equipment.perEndPlates
import com.reprise.core.equipment.platesPerSide
import com.reprise.core.equipment.rackFigure
import com.reprise.core.equipment.storableLoadKg
import com.reprise.core.equipment.toSub
import com.reprise.core.equipment.unlimited
import com.reprise.core.jsString
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SESSION_WEIGHT_LIMIT_KG
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.fromDisplay
import com.reprise.core.units.inSessionDomain
import com.reprise.core.units.toDisplay

/** What the weight sheet needs from the set it opened on. */
data class WeightTarget(
    val exerciseName: String,
    val setNumber: Int,
    val weightKg: Double?,
    val kind: LoggingKind,
    val bodyweight: Boolean,
    /** 2 when a dumbbell weight is a total: the rack's rungs are each hand's. */
    val hands: Int = 1,
)

private fun unitWord(unit: WeightUnit) = if (unit == WeightUnit.KG) "kilograms" else "pounds"

/** The field's accessible name, as frame 08 labels it; a bodyweight set adds to the body. */
fun weightFieldLabel(
    bodyweight: Boolean,
    unit: WeightUnit,
) = "${if (bodyweight) "Added weight" else "Weight"} in ${unitWord(unit)}"

/**
 * Frame 08 over the PWA's `WeightSheet`, `WeightEntry` and `PlateCalculator`: the readout and the chips
 * change the sheet's own draft; only Use writes the set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeightSheet(
    target: WeightTarget,
    focus: FocusModel,
    unit: WeightUnit,
    hidden: List<Double>,
    onHide: (Double) -> Unit,
    onShowAgain: () -> Unit,
    onUse: (Double?) -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember { mutableStateOf(target.weightKg) }
    // Draft text, so a trailing decimal point survives until the next keystroke.
    var text by remember { mutableStateOf(target.weightKg?.let { jsString(toDisplay(it, unit)) }.orEmpty()) }
    val pick = { kg: Double? ->
        draft = kg
        text = kg?.let { jsString(toDisplay(it, unit)) }.orEmpty()
    }
    val onRack = draft?.let { rackFigure(it, focus.rack, unit) }
    val dumbbell = focus.rack?.kind == "LOADABLE_DUMBBELL" || focus.rack?.kind == "FIXED_DUMBBELL"
    val loader =
        target.kind == LoggingKind.STRENGTH && !target.bodyweight && (draft ?: 0.0) > 0 && !dumbbell && !focus.rackOff
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier =
                Modifier
                    .verticalScroll(
                        rememberScrollState(),
                    ).padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
        ) {
            Overline("Weight · ${target.exerciseName} · set ${target.setNumber}")
            Readout(text, unit, weightFieldLabel(target.bodyweight, unit)) {
                text = it
                draft = decimalOf(it)?.let { value -> fromDisplay(value, unit) }
            }
            Hint("Type anything. A weight is never blocked for not being on file.")
            onRack?.let { Hint("$it on this rack.") }
            // Hidden chips stay rungs; only the offer and the written value are totals.
            // Dumbbells read the per-hand history in both modes; other kinds have none.
            val observed = focus.observedPerHand ?: focus.observed
            val chips = chipsFor(observed, focus.rack, draft?.let { it / target.hands }, hidden, hands = target.hands)
            Chips(chips, unit, target.hands, onPick = pick, onHide = onHide)
            if (hidden.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint("Hidden today: ${hidden.joinToString(", ") { formatWeight(it, unit) }} ·")
                    TextButton(onClick = onShowAgain) { Text("Show again") }
                }
            }
            if (loader) PlateLoader(draft!!, focus.rack, focus.placeName, onPick = pick)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 8.dp)) {
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
                Button(
                    onClick = {
                        onUse(draft)
                        onClose()
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    val use = draft?.let { "Use ${formatWeight(it, unit)}${onRack?.let { r -> " · $r" }.orEmpty()}" }
                    Text(use ?: "Clear weight")
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Readout(
    text: String,
    unit: WeightUnit,
    label: String,
    onText: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier.fillMaxWidth().drawBehind {
                drawLine(
                    colors.primary,
                    Offset(0f, size.height),
                    Offset(size.width, size.height),
                    strokeWidth = 2.dp.toPx(),
                )
            },
    ) {
        BasicTextField(
            value = text,
            onValueChange = onText,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle =
                MaterialTheme.typography.displayLarge.copy(
                    fontSize = 72.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                ),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
        )
        Text(
            unit.label,
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Chips(
    chips: List<Chip>,
    unit: WeightUnit,
    hands: Int,
    onPick: (Double) -> Unit,
    onHide: (Double) -> Unit,
) {
    if (chips.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { chip ->
            val shape = RoundedCornerShape(8.dp)
            val look =
                when (chip.state) {
                    ChipState.CURRENT -> {
                        Modifier.background(colors.primaryContainer, shape).border(2.dp, colors.primary, shape)
                    }

                    ChipState.USED -> {
                        Modifier.background(colors.surfaceContainerHighest, shape)
                    }

                    ChipState.NEXT -> {
                        Modifier.drawBehind {
                            drawRoundRect(
                                colors.outline,
                                cornerRadius = CornerRadius(8.dp.toPx()),
                                style =
                                    Stroke(
                                        1.dp.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                    ),
                            )
                        }
                    }

                    ChipState.REACHABLE -> {
                        Modifier.border(1.dp, colors.outlineVariant, shape)
                    }
                }
            val kg = chip.weightKg * hands
            val name = formatWeight(kg, unit)
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 56.dp)
                        .then(look)
                        .combinedClickable(
                            role = Role.Button,
                            onLongClickLabel = "Hide for today",
                            onLongClick = { onHide(chip.weightKg) },
                        ) { onPick(kg) }
                        .semantics {
                            contentDescription = name
                            selected = chip.state == ChipState.CURRENT
                        }.padding(horizontal = 12.dp),
            ) {
                Text(
                    jsString(toDisplay(kg, unit)),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (chip.state == ChipState.CURRENT) colors.onPrimaryContainer else colors.onSurface,
                )
            }
        }
    }
    Hint("■ done before   ■ now   ┅ next step   □ this place can load")
    Hint("Long-press a weight the gym is missing today to hide it for this session.")
}

/** A pair of [plate] on or off, as the COMPLETE load the server stores. Port of `PlateCalculator`. */
private class Loader(
    targetKg: Double,
    val rack: RackEntry?,
    selectedBar: Double,
) {
    val unit = rack?.unit ?: WeightUnit.KG
    val barFromRack = rack?.takeIf { it.implementCount == 1 && baseOf(it) > 0 }?.let(::baseOf)
    val options = if (unit == WeightUnit.LB) BAR_OPTIONS_LB else BAR_OPTIONS

    // The choice is kept per unit: a kg bar chosen earlier is not a pound option, so it falls back.
    val bar = barFromRack ?: selectedBar.takeIf { it in options } ?: options[0]

    // An empty tray from a rack that described plates is the truth, not a reason for the standard one.
    private val available =
        if (rack != null && rack.plates.isNotEmpty()) {
            perEndPlates(rack)
        } else {
            unlimited(if (unit == WeightUnit.LB) DEFAULT_PLATES_LB else DEFAULT_PLATES)
        }
    val tray = available.sortedByDescending { it.sizeKg }
    private val result = platesPerSide(kgToUnit(targetKg, unit), bar, available)
    val perSide = result.perSide
    val remainder = result.remainderKg

    // Built from the plates shown, never from the target: stepping from a rounded load compounds it.
    private val shownSub = perSide.sumOf { toSub(it, unit) }
    val perSideShown = shownSub / (if (unit == WeightUnit.LB) 100 else 1000)
    val barHolds = bar + 2 * perSideShown

    fun loadFor(deltaSub: Double) = storableLoadKg(toSub(bar, unit) + 2 * (shownSub + deltaSub), unit)

    fun remaining(plate: Plate) =
        if (plate.count ==
            UNLIMITED
        ) {
            UNLIMITED
        } else {
            plate.count - perSide.count { it == plate.sizeKg }
        }

    // A pair that would write a total the session cannot store is refused; the rack keeps the plate.
    fun overLimit(plate: Plate) = remaining(plate) > 0 && !inSessionDomain(loadFor(toSub(plate.sizeKg, unit)))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlateLoader(
    targetKg: Double,
    rack: RackEntry?,
    placeName: String?,
    onPick: (Double) -> Unit,
) {
    var selectedBar by remember { mutableStateOf(DEFAULT_BAR_KG) }
    val load = Loader(targetKg, rack, selectedBar)
    val unit = load.unit
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    colors.surfaceContainer,
                    RoundedCornerShape(20.dp),
                ).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Load the bar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text(
                "${formatIn(load.bar, unit)} bar",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        if (load.barFromRack == null) BarChoice(load) { selectedBar = it }
        if (load.perSide.isEmpty() && load.remainder == 0.0) {
            Text("Just the bar.", style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(
                "${formatIn(load.perSideShown, unit)} per side, heaviest at the collar",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(80.dp)) {
            Box(
                Modifier
                    .width(
                        40.dp,
                    ).height(8.dp)
                    .background(colors.onSurfaceVariant)
                    .semantics { hideFromAccessibility() },
            )
            Box(
                Modifier
                    .width(
                        6.dp,
                    ).height(20.dp)
                    .background(colors.onSurfaceVariant)
                    .semantics { hideFromAccessibility() },
            )
            load.perSide.forEach { plate ->
                val kg = if (unit == WeightUnit.LB) plate / com.reprise.core.units.LB_PER_KG else plate
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                        Modifier
                            .size(width = 28.dp, height = 80.dp)
                            .combinedClickable(role = Role.Button) { onPick(load.loadFor(-toSub(plate, unit))) }
                            .semantics { contentDescription = "Strip a ${jsString(plate)} ${unit.label} plate" },
                ) {
                    Box(
                        Modifier
                            .width(minOf(22.0, 10 + kg * 0.5).dp)
                            .height(minOf(80.0, 30 + kg * 2).dp)
                            .background(colors.primary, RoundedCornerShape(3.dp)),
                    )
                }
            }
            Box(
                Modifier
                    .weight(
                        1f,
                    ).height(8.dp)
                    .background(colors.onSurfaceVariant)
                    .semantics { hideFromAccessibility() },
            )
        }
        val described = rack != null && rack.plates.isNotEmpty() && placeName != null
        Hint(
            if (described) {
                "Tap a plate on the bar to take its pair off. Left at $placeName:"
            } else {
                "Tap a plate to add it to the bar. Tap a loaded plate to strip it."
            },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            load.tray.forEach { plate ->
                val remaining = load.remaining(plate)
                // An unlimited tray has no count to announce or print.
                val counted = remaining != UNLIMITED
                val size = jsString(plate.sizeKg)
                OutlinedButton(
                    onClick = { onPick(load.loadFor(toSub(plate.sizeKg, unit))) },
                    enabled = remaining > 0 && !load.overLimit(plate),
                    modifier =
                        Modifier.heightIn(min = 48.dp).semantics {
                            contentDescription =
                                "Add a pair of $size ${unit.label} plates" + if (counted) ", $remaining left" else ""
                        },
                ) { Text(if (counted) "$size ×$remaining" else size) }
            }
        }
        // Never rounded away: a calculator that answers 60 for 61 has the user load something else.
        if (load.remainder > 0) {
            Warn(
                "${formatIn(
                    load.remainder,
                    unit,
                )} short. No plate here makes it up, so the bar holds ${formatIn(load.barHolds, unit)}.",
            )
        }
        if (load.tray.any(load::overLimit)) {
            Warn(
                "A pair that would put the bar over the ${jsString(
                    SESSION_WEIGHT_LIMIT_KG,
                )} kg session limit is disabled.",
            )
        }
        if (load.remainder < 0) Warn("The bar alone is heavier than this.")
    }
}

@Composable
private fun Warn(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

@Composable
private fun BarChoice(
    load: Loader,
    onChoose: (Double) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = {
            open = true
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Bar: ${formatIn(load.bar, load.unit)}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            load.options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(formatIn(option, load.unit)) },
                    onClick = {
                        onChoose(option)
                        open = false
                    },
                )
            }
        }
    }
}
