package com.reprise.app.session.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.SET_NOTE_MAX
import com.reprise.core.session.SetType

/** A set type as the ledger and the set sheet show it. Port of `web/src/features/session/setTypes.ts`. */
data class SetTypeText(
    val type: SetType,
    /** Replaces the set number in the ledger; a working set keeps its number. */
    val glyph: String?,
    /** The segment's label, as frame 09 draws it. */
    val label: String,
    val says: String,
)

val SET_TYPES =
    listOf(
        SetTypeText(SetType.WORKING, null, "Working", "Counts toward records, progression and muscle balance."),
        SetTypeText(SetType.WARMUP, "W", "Warm-up", "Left out of records, progression and muscle balance."),
        SetTypeText(
            SetType.DROP,
            "D",
            "Drop",
            "A lighter set straight after. Counts toward records and balance; progression skips it.",
        ),
        SetTypeText(SetType.FAILURE, "F", "Failure", "The last rep you could do. Counts like a working set."),
    )

fun setTypeOf(type: SetType) = SET_TYPES.first { it.type == type }

/** Frame 09: the set's type, written at once, and its note, capped at the server's limit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetSheet(
    exerciseName: String,
    set: ExerciseSet,
    equipment: String?,
    onPerSide: (Boolean) -> Unit,
    onType: (SetType) -> Unit,
    onNote: (String?) -> Unit,
    onClose: () -> Unit,
) {
    var note by remember { mutableStateOf(set.note.orEmpty()) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
        ) {
            Column {
                Overline(exerciseName)
                Text(
                    "Set ${set.setIndex + 1}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Kind of set", style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SET_TYPES.forEachIndexed { index, type ->
                        SegmentedButton(
                            selected = set.setType == type.type,
                            onClick = { onType(type.type) },
                            shape = SegmentedButtonDefaults.itemShape(index, SET_TYPES.size),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(type.label, maxLines = 1) }
                    }
                }
                Text(
                    setTypeOf(set.setType).says,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (equipment == "dumbbell" || set.perSide) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Weight is", style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = set.perSide,
                            onClick = { if (!set.perSide) onPerSide(true) },
                            shape = SegmentedButtonDefaults.itemShape(0, 2),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Per hand") }
                        SegmentedButton(
                            selected = !set.perSide,
                            onClick = { if (set.perSide) onPerSide(false) },
                            shape = SegmentedButtonDefaults.itemShape(1, 2),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Total") }
                    }
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = {
                    note = it.take(SET_NOTE_MAX)
                    onNote(note.ifEmpty { null })
                },
                label = { Text("Note for this set") },
                supportingText = { Text("${note.length} / $SET_NOTE_MAX", modifier = Modifier.fillMaxWidth()) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Done") }
        }
    }
}
