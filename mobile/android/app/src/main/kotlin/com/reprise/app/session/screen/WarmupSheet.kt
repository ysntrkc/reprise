package com.reprise.app.session.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.core.session.WarmupRung
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight

/** The rungs offered for an exercise, and what they were built from. */
data class Warmups(
    val rungs: List<WarmupRung>,
    val workingKg: Double,
    /** How many sets the exercise can still take (the server caps one at 100). */
    val room: Int,
)

/**
 * The ladder step a rung came from. `warmupRungs` gives the bar ten reps and each fraction its own
 * count, so the reps name the step even when a rung was left out.
 */
fun rungStep(rung: WarmupRung): String =
    when (rung.reps) {
        10 -> "bar"
        5 -> "40 %"
        3 -> "60 %"
        else -> "80 %"
    }

private fun rungLabel(
    rung: WarmupRung,
    unit: WeightUnit,
) = "${formatWeight(rung.weightKg, unit)} × ${rung.reps}"

/** Frame 10: the rungs before adding, each removable; every one can be changed once it is a set. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WarmupSheet(
    exerciseName: String,
    warmups: Warmups,
    placeName: String?,
    unit: WeightUnit,
    onAdd: (List<WarmupRung>) -> Unit,
    onClose: () -> Unit,
) {
    val rows = remember { mutableStateListOf(*warmups.rungs.toTypedArray()) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp),
        ) {
            Column {
                Overline("$exerciseName · first working set ${formatWeight(warmups.workingKg, unit)}")
                Text(
                    "Warm-up sets",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                val rounded = placeName?.let { "Rounded down to what $it can load. " }.orEmpty()
                Text(
                    "${rounded}Remove any you don't want; you can change each one after adding.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Column {
                rows.forEachIndexed { index, rung ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val label = rungLabel(rung, unit)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(min = 56.dp),
                    ) {
                        Text("W", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(32.dp))
                        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(
                            rungStep(rung),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        IconButton(onClick = { rows.removeAt(index) }) { Icon(Icons.Rounded.Close, "Remove $label") }
                    }
                }
            }
            Text(
                "Rest after a warm-up set is 1:00.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
                Button(
                    onClick = {
                        onAdd(rows.toList())
                        onClose()
                    },
                    enabled = rows.isNotEmpty() && rows.size <= warmups.room,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) {
                    Text(
                        when (rows.size) {
                            0 -> "Add warm-up sets"
                            1 -> "Add 1 warm-up set"
                            else -> "Add ${rows.size} warm-up sets"
                        },
                    )
                }
            }
        }
    }
}
