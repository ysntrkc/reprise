package com.reprise.app.symptom

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.reprise.core.MirrorRow
import com.reprise.core.symptom.BODY_REGIONS
import com.reprise.core.symptom.regionLabel
import com.reprise.core.text

internal const val NEW_ISSUE_OPTION = "new"

@Composable
internal fun RegionPickerSheet(
    selected: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    emptyLabel: String? = null,
    title: String = "Body region",
) {
    val options = listOfNotNull(emptyLabel?.let { null to it }) + BODY_REGIONS.map { it to regionLabel(it) }
    SymptomPickerSheet(title, options, selected, onDismiss, onSelect)
}

@Composable
internal fun IssuePickerSheet(
    issues: List<MirrorRow>,
    selected: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    emptyLabel: String? = "None",
    allowNew: Boolean = false,
) {
    val options =
        buildList {
            if (emptyLabel != null) add(null to emptyLabel)
            addAll(issues.map { it.id to it.data.text("title").orEmpty() })
            if (allowNew && selected != null && selected != NEW_ISSUE_OPTION && issues.none { it.id == selected }) {
                add(selected to "Deleted issue")
            }
            if (allowNew) add(NEW_ISSUE_OPTION to "New issue")
        }
    SymptomPickerSheet("Issue", options, selected, onDismiss, onSelect)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SymptomPickerSheet(
    title: String,
    options: List<Pair<String?, String>>,
    selected: String?,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            IconButton(onClick = onDismiss, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Close")
            }
        }
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .selectableGroup()
                .testTag("diary-filter-options"),
            state = rememberLazyListState(options.indexOfFirst { it.first == selected }.coerceAtLeast(0)),
        ) {
            items(options) { (value, label) ->
                val checked = value == selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .background(if (checked) colors.secondaryContainer else Color.Transparent)
                        .selectable(checked, role = Role.RadioButton) {
                            onSelect(value)
                            onDismiss()
                        }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val color = if (checked) colors.onSecondaryContainer else colors.onSurface
                    Text(label, Modifier.weight(1f), color = color)
                    if (checked) Icon(Icons.Rounded.Check, contentDescription = null, tint = color)
                }
            }
        }
    }
}
