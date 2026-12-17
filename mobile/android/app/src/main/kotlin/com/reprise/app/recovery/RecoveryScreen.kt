package com.reprise.app.recovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.stats.MutedText
import com.reprise.app.stats.StatusCard
import com.reprise.core.balance.muscleLabel
import com.reprise.core.jsString
import com.reprise.core.recovery.MuscleRecovery
import com.reprise.core.recovery.Recovery
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatTonnage
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecoveryScreen(
    recovery: Recovery?,
    onBack: () -> Unit,
    unit: WeightUnit = WeightUnit.KG,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Recovery", Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Stats")
                }
            },
        )
        if (recovery == null) {
            StatusCard("Loading recovery")
        } else {
            RecoveryDetails(recovery, unit, Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecoveryDetails(
    recovery: Recovery,
    unit: WeightUnit,
    modifier: Modifier,
) {
    var selected by rememberSaveable { mutableStateOf("chest") }
    val targets =
        remember { recovery.muscles.associate { it.muscle to (BringIntoViewRequester() to FocusRequester()) } }
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(
                rememberScrollState(),
            ).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MutedText("Tap a region or choose a muscle below.")
        RecoveryMap(recovery.muscles, selected) { muscle ->
            selected = muscle
            val (location, focus) = targets.getValue(muscle)
            scope.launch {
                location.bringIntoView()
                focus.requestFocus()
            }
        }
        Column {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Muscles", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                MutedText("Last 7 days")
            }
            MutedText("Assisted sets add 0 ${unit.label} to volume.")
        }
        Column {
            HorizontalDivider()
            recovery.muscles.forEach { row ->
                val (location, focus) = targets.getValue(row.muscle)
                MuscleRow(
                    row,
                    unit,
                    row.muscle == selected,
                    Modifier.bringIntoViewRequester(location).focusRequester(focus),
                ) {
                    selected = row.muscle
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun MuscleRow(
    row: MuscleRecovery,
    unit: WeightUnit,
    selected: Boolean,
    modifier: Modifier,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(if (selected) Modifier.background(colors.primaryContainer) else Modifier)
            .selectable(selected = selected, role = Role.Button, onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(muscleLabel(row.muscle), style = MaterialTheme.typography.titleSmall)
                if (selected) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp))
            }
            RecoveryStatus(row.state)
            val hours = row.hoursSinceLastTrained?.roundToLong()
            MutedText(if (hours == null) "Not trained yet" else "Last trained $hours h ago")
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(formatTonnage(row.volumeKg7d, unit), style = MaterialTheme.typography.titleMedium)
            MutedText("${jsString(row.hardSets7d)} hard ${if (row.hardSets7d == 1.0) "set" else "sets"}")
        }
    }
}
