package com.reprise.app.symptom

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.core.MirrorRow
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.text
import kotlinx.coroutines.flow.Flow

@Composable
internal fun WaitingLinks(
    model: DiaryViewModel,
    id: String,
    onRemove: (SymptomLink) -> Unit,
    onChoose: (SymptomLink) -> Unit,
) {
    val broken by remember(model, id) { model.brokenLinks(id) }.collectAsStateWithLifecycle(initialValue = null)
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon =
                    if (broken?.status ==
                        BrokenStatus.BROKEN
                    ) {
                        Icons.Rounded.LinkOff
                    } else {
                        Icons.Rounded.HourglassTop
                    }
                Icon(icon, contentDescription = null, tint = colors.tertiary, modifier = Modifier.size(20.dp))
                Text("Waiting for linked record", color = colors.tertiary, style = MaterialTheme.typography.titleSmall)
            }
            if (broken?.status == BrokenStatus.NOT_ACCEPTED_YET) {
                DiaryMutedText("The server has not accepted a linked record yet. Edit this entry to remove a link.")
            }
            if (broken?.deletedSession == true) {
                DiaryMutedText("The session this links to was deleted before it reached the server.")
            }
            broken?.links.orEmpty().forEach { link ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val target = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    FilledTonalButton(onClick = { onRemove(link) }, modifier = target) {
                        Text("Remove ${link.key} link")
                    }
                    TextButton(onClick = { onChoose(link) }, modifier = target) {
                        Text("Choose another ${link.key}")
                    }
                }
            }
        }
    }
}

@Composable
internal fun RepairPicker(
    link: SymptomLink,
    entry: MirrorRow,
    choicesFlow: Flow<SymptomChoices>,
    onDismiss: () -> Unit,
    onChoose: (String) -> Unit,
) {
    val choices by choicesFlow.collectAsStateWithLifecycle(initialValue = SymptomChoices())
    val onSelect: (String?) -> Unit = { it?.let(onChoose) }
    when (link) {
        SymptomLink.SESSION -> {
            val options = choices.sessions.filterNot { it.first == entry.data.text("relatedSessionId") }
            SymptomPickerSheet("Session", options, selected = null, onDismiss, onSelect)
        }

        SymptomLink.EXERCISE -> {
            val options = choices.exercises.filterNot { it.first == entry.data.text("relatedExerciseId") }
            SymptomPickerSheet("Exercise", options, selected = null, onDismiss, onSelect)
        }

        SymptomLink.ISSUE -> {
            val options = choices.issues.open.filterNot { it.id == entry.data.text("issueId") }
            IssuePickerSheet(options, selected = null, onDismiss, onSelect, emptyLabel = null)
        }
    }
}
