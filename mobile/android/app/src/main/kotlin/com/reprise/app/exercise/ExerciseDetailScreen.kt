package com.reprise.app.exercise

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.session.today.formatDay
import com.reprise.app.ui.Overline
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.setLabel
import com.reprise.core.session.LoggingKind
import java.net.URI

@Composable
fun ExerciseDetailScreen(
    viewModel: ExerciseDetailViewModel,
    loadPicture: suspend (String, Int) -> Bitmap?,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onDeleted: () -> Unit,
    onProgress: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmVersion by rememberSaveable { mutableStateOf<Int?>(null) }
    var menu by rememberSaveable { mutableStateOf(false) }
    val model = state
    val exercise = model?.exercise
    BackHandler(enabled = viewModel.deleting) {}
    Column(Modifier.fillMaxSize()) {
        ExerciseAppBar(onBack = onBack, backEnabled = !viewModel.deleting) {
            if (exercise?.ownerId != null) {
                IconButton(onClick = { menu = true }, enabled = !viewModel.deleting) {
                    Icon(Icons.Rounded.MoreVert, "More")
                }
                ExerciseMenu(menu, { menu = false }, onEdit) { confirmVersion = exercise.version }
            }
        }
        Column(
            Modifier
                .weight(
                    1f,
                ).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            viewModel.error?.let { ExerciseNotice(it, isError = true) }
            when {
                model == null -> Text("Loading…")
                exercise == null -> Text(MISSING_EXERCISE)
                else -> ExerciseDetailContent(exercise, model, loadPicture, !viewModel.deleting, onProgress)
            }
        }
    }
    val version = confirmVersion
    if (version != null && exercise?.ownerId != null) {
        DeleteExerciseDialog({ confirmVersion = null }) {
            confirmVersion = null
            viewModel.delete(version, onDeleted)
        }
    }
}

@Composable
internal fun ExerciseAppBar(
    onBack: () -> Unit,
    backEnabled: Boolean,
    close: Boolean = false,
    title: String? = null,
    actions: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, enabled = backEnabled) {
            Icon(
                if (close) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back to exercises",
            )
        }
        Row(Modifier.weight(1f)) {
            title?.let { Text(it, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
        }
        actions()
    }
}

@Composable
private fun ExerciseMenu(
    expanded: Boolean,
    close: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val error = MaterialTheme.colorScheme.error
    DropdownMenu(expanded, onDismissRequest = close) {
        DropdownMenuItem(
            text = { Text("Edit") },
            onClick = {
                close()
                onEdit()
            },
            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        DropdownMenuItem(
            text = { Text("Delete…", color = error) },
            onClick = {
                close()
                onDelete()
            },
            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = error) },
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

@Composable
private fun DeleteExerciseDialog(
    cancel: () -> Unit,
    confirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Delete this exercise?") },
        text = { Text("This cannot be undone.") },
        dismissButton = {
            TextButton(onClick = cancel, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        },
        confirmButton = {
            TextButton(onClick = confirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Yes, delete", color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
private fun ExerciseDetailContent(
    exercise: CatalogueExercise,
    model: ExerciseDetailState,
    loadPicture: suspend (String, Int) -> Bitmap?,
    progressEnabled: Boolean,
    onProgress: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(exercise.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        val facts =
            listOfNotNull(exercise.equipment, exercise.level, exercise.mechanic, exercise.force, exercise.category)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            facts.forEach { ExerciseTag(it) }
            if (exercise.ownerId != null) ExerciseTag("Mine", mine = true)
        }
    }
    ExercisePictures(exercise, loadPicture)
    model.last?.let { last ->
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Overline("Your last time")
                Text(listOfNotNull(formatDay(last.performedOn), model.place).joinToString(" · "))
                if (last.sets.isNotEmpty()) {
                    Text(
                        last.sets.joinToString(" · ") { setLabel(it.set, it.kind, model.unit) },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                }
            }
        }
    }
    ProgressRow(progressEnabled, onProgress)
    ExerciseFacts(exercise)
    if (exercise.instructions.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Overline("How to")
            exercise.instructions.forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${index + 1}.", style = MaterialTheme.typography.bodyMedium)
                    Text(step, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    Attribution(exercise)
}

@Composable
private fun ProgressRow(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Open exercise stats", onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Insights, contentDescription = null)
        Text("Progress", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
    }
}

@Composable
private fun ExerciseFacts(exercise: CatalogueExercise) {
    val facts =
        listOf(
            "Main" to exercise.primaryMuscles.joinToString(", "),
            "Also" to exercise.secondaryMuscles.joinToString(", "),
            "Logged as" to exercise.defaultKind.label,
        ).filter { (_, value) -> value.isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        facts.forEach { (label, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    label,
                    Modifier.widthIn(min = 64.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

internal val LoggingKind.label: String
    get() =
        when (this) {
            LoggingKind.STRENGTH -> "Strength"
            LoggingKind.CARDIO -> "Cardio"
            LoggingKind.HOLD -> "Hold"
        }

@Composable
internal fun ExerciseTag(
    text: String,
    mine: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (mine) colors.primaryContainer else colors.surfaceContainerHighest,
        contentColor = if (mine) colors.onPrimaryContainer else colors.onSurfaceVariant,
        shape = RoundedCornerShape(8.dp),
    ) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun ExerciseNotice(
    message: String,
    isError: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier =
            Modifier.fillMaxWidth().semantics {
                liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
            },
        color = if (isError) colors.errorContainer else colors.surfaceContainerHigh,
        contentColor = if (isError) colors.onErrorContainer else colors.onSurfaceVariant,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (isError) Icons.Rounded.Error else Icons.Rounded.CloudOff, null)
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The catalogue source's credit; the user's own exercises carry none. */
@Composable
private fun Attribution(exercise: CatalogueExercise) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val links = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))
    val credit =
        when (exercise.source) {
            "WGER" -> wgerCredit(exercise, links)
            "FREE_EXERCISE_DB" -> freeExerciseDbCredit(links)
            else -> return
        }
    Text(credit, color = color, style = MaterialTheme.typography.bodySmall)
}

private fun freeExerciseDbCredit(links: TextLinkStyles) =
    buildAnnotatedString {
        append("From ")
        withLink(
            LinkAnnotation.Url("https://github.com/yuhonas/free-exercise-db", links),
        ) { append("free-exercise-db") }
        append(" · ")
        withLink(LinkAnnotation.Url("https://unlicense.org/", links)) { append("Public domain (Unlicense)") }
        append(" · Pictures from the same collection.")
    }

private fun wgerCredit(
    exercise: CatalogueExercise,
    links: TextLinkStyles,
) = buildAnnotatedString {
    append("From ")
    val source =
        exercise.sourceUrl?.let { url ->
            runCatching { URI(url) }.getOrNull()?.takeIf { it.scheme == "https" && it.host == "wger.de" }
        }
    if (source == null) {
        append("wger.de")
    } else {
        withLink(LinkAnnotation.Url(source.toString(), links)) { append("wger.de") }
    }
    exercise.licenseCode?.let { code ->
        append(" · Licence ")
        val (label, path) =
            when (code) {
                "CC-BY-SA-3.0" -> "CC BY-SA 3.0" to "licenses/by-sa/3.0/"
                "CC-BY-SA-4.0" -> "CC BY-SA 4.0" to "licenses/by-sa/4.0/"
                "CC0-1.0" -> "CC0 1.0" to "publicdomain/zero/1.0/"
                else -> code to null
            }
        if (path ==
            null
        ) {
            append(label)
        } else {
            withLink(LinkAnnotation.Url("https://creativecommons.org/$path", links)) {
                append(label)
            }
        }
    }
    exercise.licenseAuthor?.let { append(" · By $it") }
    append(" · Formatting converted to plain text.")
}
