package com.reprise.app.place

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.reprise.app.ui.Overline

/** Frame 23: every place, what it holds, and a new one. */
@Composable
fun PlacesScreen(
    viewModel: PlacesViewModel,
    onEdit: (String) -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp),
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Settings") }
            Text(
                "Places and equipment",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() },
            )
        }
        val s = state ?: return@Column
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            viewModel.error?.let {
                Text(
                    it,
                    color = colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            if (s.active.isEmpty()) {
                Text("No places yet.", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            } else {
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                    Column {
                        s.active.forEachIndexed { index, place ->
                            if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                            PlaceRow(place, { onEdit(place.id) }) { viewModel.archive(place) }
                        }
                    }
                }
            }
            if (s.archived.isNotEmpty()) {
                Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceContainerLow) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { showArchived = !showArchived }
                                    .heightIn(min = 48.dp),
                        ) {
                            Text(
                                "Archived (${s.archived.size})",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(if (showArchived) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                        }
                        if (showArchived) {
                            s.archived.forEach { place ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(place.name, modifier = Modifier.weight(1f))
                                    TextButton(
                                        onClick = { viewModel.bringBack(place) },
                                        modifier =
                                            Modifier
                                                .heightIn(min = 48.dp)
                                                .semantics { contentDescription = "Bring back ${place.name}" },
                                    ) { Text("Bring back") }
                                }
                            }
                        }
                    }
                }
            }
            Overline("Add a place", Modifier.padding(top = 8.dp, start = 4.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(MAX_PLACE_NAME) },
                label = { Text("Name") },
                singleLine = true,
                supportingText = {
                    Text(
                        "${name.length} / $MAX_PLACE_NAME",
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (viewModel.isDuplicate(name)) {
                Text(
                    "You already have a place named \"${name.trim()}\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
            Button(
                onClick = { viewModel.add(name) { name = "" } },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("Add place") }
        }
    }
}

@Composable
private fun PlaceRow(
    place: PlaceCard,
    onEdit: () -> Unit,
    onArchive: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val verb = if (place.described) "Edit" else "Describe"
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 16.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier =
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Button, onClick = onEdit)
                    .semantics(mergeDescendants = true) { contentDescription = "$verb equipment at ${place.name}" },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(place.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (place.described) "Described" else "Learned",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (place.described) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    modifier =
                        Modifier
                            .background(
                                if (place.described) colors.primaryContainer else colors.surfaceContainerHighest,
                                RoundedCornerShape(8.dp),
                            ).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            place.lines.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Text(
                "$verb equipment ›",
                style = MaterialTheme.typography.bodySmall,
                color = colors.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        OutlinedButton(
            onClick = onArchive,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Archive ${place.name}" },
        ) { Text("Archive") }
    }
}
