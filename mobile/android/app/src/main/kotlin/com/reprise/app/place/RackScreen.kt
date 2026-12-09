package com.reprise.app.place

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reprise.app.session.screen.decimalOf
import com.reprise.app.ui.Overline
import com.reprise.core.equipment.EntryField
import com.reprise.core.equipment.LegacyRackEntry
import com.reprise.core.equipment.MAX_PLATE_COUNT
import com.reprise.core.equipment.NativeRackEntry
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.RackMode
import com.reprise.core.equipment.RackPlate
import com.reprise.core.equipment.identityOf
import com.reprise.core.equipment.implementCountFor
import com.reprise.core.equipment.kindName
import com.reprise.core.equipment.pairName
import com.reprise.core.equipment.reachIn
import com.reprise.core.equipment.validateEntry
import com.reprise.core.jsString
import com.reprise.core.units.WeightUnit

/** Only how far a full rack's preview walks; it bounds nothing saved. */
private const val PREVIEW_CEILING_KG = 200.0

/** The chips shown; the headline count stays the whole ladder. */
private const val PREVIEW_CHIPS = 12

private val MODES = listOf(RackMode.COUNT to "Count", RackMode.RANGE to "Range", RackMode.PLENTIFUL to "Full rack")

/** [this] with its fields replaced, in its own wire form: a legacy entry never gains native fields. */
private fun RackEntry.with(
    mode: RackMode = this.mode,
    base: Double = this.base,
    step: Double? = this.step,
    min: Double? = this.min,
    max: Double? = this.max,
    plates: List<RackPlate> = this.plates,
): RackEntry =
    when (this) {
        is LegacyRackEntry -> copy(mode = mode, base = base, step = step, min = min, max = max, plates = plates)
        is NativeRackEntry -> copy(mode = mode, base = base, step = step, min = min, max = max, plates = plates)
    }

/** Frame 24: one place's equipment. */
@Composable
fun RackScreen(
    viewModel: RackViewModel,
    onSaved: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BackHandler(enabled = !viewModel.saving, onBack = onBack)
    if (!viewModel.loaded) return
    if (!viewModel.found) {
        Column(Modifier.padding(16.dp)) {
            Text("This place is not on this device.")
            TextButton(onClick = onBack) { Text("Back to places") }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp),
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Places") }
                Text(
                    viewModel.name,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() },
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                Text(
                    "Describe only what's limited. Anything not listed counts as a full rack.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                viewModel.error?.let {
                    Text(
                        it,
                        color = colors.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
                viewModel.paired.forEach { kind ->
                    val lifts =
                        when {
                            kind == "BARBELL" -> "barbell"
                            kind.endsWith("DUMBBELL") -> "dumbbell"
                            else -> kindName(kind).lowercase()
                        }
                    Notice {
                        Text("Two ${pairName(kind)} here", fontWeight = FontWeight.Bold)
                        Text(
                            "Weight suggestions for $lifts lifts are off until one is removed. Remove the one you don't use.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                if (viewModel.entries.isEmpty() && viewModel.duplicates.isEmpty()) {
                    Text(
                        "No equipment described yet. Reprise just assumes a full rack until you add some.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                viewModel.entries.forEach { entry ->
                    val identity = identityOf(entry)
                    androidx.compose.runtime.key(identity) {
                        EntryCard(entry, { viewModel.update(identity, it) }) { viewModel.remove(entry) }
                    }
                }
                viewModel.duplicates.forEach { (kind, unit) ->
                    Card {
                        Header(kindName(kind), unit)
                        Text(
                            "${kindName(
                                kind,
                            )} (${unit.label}) is listed more than once, so it cannot be edited here. " +
                                "The other equipment can still be changed.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                viewModel.adding?.let { draft -> AddingCard(draft, viewModel) }
                viewModel.addable.forEach { kind ->
                    OutlinedButton(
                        onClick = { viewModel.startAdding(kind) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("+ Add ${kindName(kind).lowercase()}") }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            TextButton(onClick = onBack, enabled = !viewModel.saving, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Cancel")
            }
            Button(
                onClick = { viewModel.save(onSaved) },
                enabled = !viewModel.saving,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(if (viewModel.saving) "Saving…" else "Save equipment") }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) =
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(16.dp)) { content() }
    }

@Composable
private fun Notice(content: @Composable () -> Unit) =
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        ) { content() }
    }

/** The entry's name and its unit, fixed once the entry exists: a tag, never a control. */
@Composable
private fun Header(
    title: String,
    unit: WeightUnit,
    action: (@Composable () -> Unit)? = null,
) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Text(
        unit.label.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier =
            Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
    )
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) { action?.invoke() }
}

@Composable
private fun AddingCard(
    draft: NewEntry,
    viewModel: RackViewModel,
) = Card {
    Overline("New · ${kindName(draft.kind).lowercase()}")
    Text("Which unit is printed on them?", style = MaterialTheme.typography.bodyMedium)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        WeightUnit.entries.forEachIndexed { index, unit ->
            SegmentedButton(
                selected = draft.unit == unit,
                onClick = { viewModel.chooseUnit(unit) },
                shape = SegmentedButtonDefaults.itemShape(index, WeightUnit.entries.size),
            ) { Text(unit.label) }
        }
    }
    OutlinedButton(onClick = viewModel::add, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text("Continue in ${draft.unit.label}")
    }
}

/** A decimal field that keeps what is typed and reports the value it reads, null when empty. */
@Composable
private fun NumberField(
    label: String,
    value: Double?,
    unit: WeightUnit,
    error: String?,
    modifier: Modifier = Modifier,
    onValue: (Double?) -> Unit,
) {
    var text by remember { mutableStateOf(value?.let(::jsString).orEmpty()) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onValue(decimalOf(it))
        },
        label = { Text(label) },
        suffix = { Text(unit.label) },
        isError = error != null,
        supportingText = error?.let { message -> @Composable { Text(message) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun EntryCard(
    entry: RackEntry,
    onChange: (RackEntry) -> Unit,
    onRemove: () -> Unit,
) = Card {
    val unit = entry.unit
    val errors = validateEntry(entry)
    Header(kindName(entry.kind), unit) {
        TextButton(
            onClick = onRemove,
            modifier = Modifier.semantics { contentDescription = "Remove ${kindName(entry.kind)} (${unit.label})" },
        ) { Text("Remove") }
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        MODES.forEachIndexed { index, (mode, label) ->
            SegmentedButton(
                selected = entry.mode == mode,
                onClick = { onChange(entry.with(mode = mode)) },
                shape = SegmentedButtonDefaults.itemShape(index, MODES.size),
            ) { Text(label) }
        }
    }
    val bar = entry.kind == "BARBELL"
    if (entry.mode != RackMode.RANGE) {
        // A native loadable handle starts at 0, which means "not entered yet".
        val shown = entry.base.takeUnless { entry is NativeRackEntry && entry.kind == "LOADABLE_DUMBBELL" && it == 0.0 }
        NumberField(if (bar) "Bar weight" else "Handle weight", shown, unit, errors[EntryField.BASE]) {
            onChange(entry.with(base = it ?: 0.0))
        }
    }
    when (entry.mode) {
        RackMode.COUNT -> {
            Plates(entry, errors[EntryField.PLATES], onChange)
        }

        RackMode.RANGE -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField("Lightest", entry.min, unit, errors[EntryField.MIN], Modifier.weight(1f)) {
                    onChange(entry.with(min = it))
                }
                NumberField("Heaviest", entry.max, unit, errors[EntryField.MAX], Modifier.weight(1f)) {
                    onChange(entry.with(max = it))
                }
                NumberField("Step", entry.step, unit, errors[EntryField.STEP], Modifier.weight(1f)) {
                    onChange(entry.with(step = it))
                }
            }
        }

        RackMode.PLENTIFUL -> {
            NumberField("Smallest jump", entry.step, unit, errors[EntryField.STEP]) { onChange(entry.with(step = it)) }
            Text(
                "Reprise just assumes a full rack: every weight above the ${if (bar) "bar" else "handle"}, " +
                    "stepped by the smallest jump.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    val reach = if (errors.isEmpty()) reachIn(entry.sized(), PREVIEW_CEILING_KG) else emptyList()
    Reach(reach, unit)
}

@Composable
private fun Plates(
    entry: RackEntry,
    error: String?,
    onChange: (RackEntry) -> Unit,
) {
    val unit = entry.unit
    val implements = implementCountFor(entry.kind) ?: entry.implementCount
    var size by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf<String?>(null) }
    Overline("Plates · total${if (implements == 2) ", both handles" else ""}")
    entry.plates.forEach { plate ->
        val named = "${jsString(plate.size)} ${unit.label}"
        val step = { delta: Int ->
            val next =
                entry.plates.map {
                    if (it.size == plate.size) it.copy(count = it.count + delta) else it
                }
            onChange(entry.with(plates = next))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(jsString(plate.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(48.dp))
            Column(Modifier.weight(1f)) {
                val per = plate.count / (implements * 2)
                Text(
                    "$per ${if (entry.kind == "BARBELL") "per side" else "per end, each handle"}",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(
                    onClick = {
                        refused = null
                        onChange(entry.with(plates = entry.plates.filter { it.size != plate.size }))
                    },
                    modifier = Modifier.semantics { contentDescription = "Remove $named plate size" },
                ) { Text("Remove size") }
            }
            FilledTonalIconButton(
                onClick = { step(-1) },
                enabled = plate.count > 0,
                modifier = Modifier.semantics { contentDescription = "Fewer $named plates" },
            ) { Text("−") }
            Text(
                "${plate.count}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.width(32.dp),
            )
            FilledTonalIconButton(
                onClick = { step(1) },
                enabled = plate.count < MAX_PLATE_COUNT,
                modifier = Modifier.semantics { contentDescription = "More $named plates" },
            ) { Text("+") }
        }
    }
    val shown = refused ?: error
    OutlinedTextField(
        value = size,
        onValueChange = {
            size = it
            refused = null
        },
        label = { Text("New plate size (${unit.label})") },
        isError = shown != null,
        supportingText = shown?.let { message -> @Composable { Text(message) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(
        onClick = {
            val value = decimalOf(size)?.takeIf { it > 0 && entry.plates.none { p -> p.size == it } }
            if (value != null) {
                val next = entry.with(plates = entry.plates + RackPlate(value, 0))
                refused = validateEntry(next)[EntryField.PLATES]
                if (refused == null) {
                    onChange(next)
                    size = ""
                }
            }
        },
        modifier = Modifier.heightIn(min = 48.dp),
    ) { Text("+ Add a plate size") }
}

/** "Can reach": the whole count, the first chips, and how far the rest go. */
@Composable
private fun Reach(
    weights: List<Double>,
    unit: WeightUnit,
) = Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Overline("Can reach", Modifier.weight(1f))
            Text(
                "${weights.size} weight${if (weights.size == 1) "" else "s"}",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        if (weights.isNotEmpty()) {
            Text(
                weights.take(PREVIEW_CHIPS).joinToString(" · ") { jsString(it) },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (weights.size > PREVIEW_CHIPS) {
            Text(
                "+ ${weights.size - PREVIEW_CHIPS} more, up to ${jsString(weights.last())} ${unit.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
