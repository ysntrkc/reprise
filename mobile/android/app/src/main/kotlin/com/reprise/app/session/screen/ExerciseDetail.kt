package com.reprise.app.session.screen

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.reprise.app.exercise.ExercisePictures
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.SessionExercise

private val KINDS =
    listOf(
        LoggingKind.STRENGTH to "Strength",
        LoggingKind.CARDIO to "Cardio",
        LoggingKind.HOLD to "Hold",
    )

/**
 * Frame 17: the exercise's facts and instructions, and this session's cue and logging kind. Port of
 * the PWA's `ExerciseDetailSheet`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailSheet(
    exercise: SessionExercise,
    name: String,
    catalogue: CatalogueExercise?,
    fromRoutine: Boolean,
    readOnly: Boolean,
    onKind: (LoggingKind) -> Unit,
    onCue: (String) -> Unit,
    loadPicture: suspend (String, Int) -> Bitmap?,
    onClose: () -> Unit,
    onRecordSymptom: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    // Typing lives here: the write is async and would otherwise snatch the text back.
    var cue by remember(exercise.id) { mutableStateOf(exercise.note.orEmpty()) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier =
                Modifier
                    .verticalScroll(
                        rememberScrollState(),
                    ).padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                catalogue?.let { Facts(it) }
            }
            if (catalogue != null) ExercisePictures(catalogue, loadPicture)
            OutlinedTextField(
                value = cue,
                onValueChange = {
                    cue = it
                    onCue(it)
                },
                label = { Text("Cue for this exercise") },
                supportingText =
                    if (fromRoutine) {
                        { Text("Came from the routine. Changing it here changes this session only.") }
                    } else {
                        null
                    },
                readOnly = readOnly,
                modifier = Modifier.fillMaxWidth(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Logged as", style = MaterialTheme.typography.titleMedium)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    KINDS.forEachIndexed { index, (kind, label) ->
                        SegmentedButton(
                            selected = exercise.kind == kind,
                            onClick = { onKind(kind) },
                            enabled = !readOnly,
                            shape = SegmentedButtonDefaults.itemShape(index, KINDS.size),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(label) }
                    }
                }
            }
            if (onRecordSymptom != null) {
                OutlinedButton(onClick = onRecordSymptom, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Record a symptom for $name")
                }
            }
            catalogue?.instructions?.takeIf { it.isNotEmpty() }?.let { steps ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("How to", style = MaterialTheme.typography.titleMedium)
                    steps.forEachIndexed { index, step ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "${index + 1}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                            )
                            Text(step, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Facts(catalogue: CatalogueExercise) {
    val colors = MaterialTheme.colorScheme
    val tags = listOfNotNull(catalogue.equipment, catalogue.level)
    if (tags.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach {
                Text(
                    it,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier =
                        Modifier
                            .background(colors.surfaceContainerHighest, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
    if (catalogue.primaryMuscles.isNotEmpty()) {
        Text(
            buildAnnotatedString {
                append("Works ")
                withStyle(
                    SpanStyle(fontWeight = FontWeight.SemiBold),
                ) { append(catalogue.primaryMuscles.joinToString(", ")) }
                if (catalogue.secondaryMuscles.isNotEmpty()) {
                    append(
                        " · also ${catalogue.secondaryMuscles.joinToString(", ")}",
                    )
                }
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}
