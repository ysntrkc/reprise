package com.reprise.app.conflict

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.OutboxEntity
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.settings.Preferences
import com.reprise.core.session.parseMirroredSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

const val COULD_NOT_SAVE = "Could not save your choice. Try again."

/** One copy as a card shows it. */
data class Side(
    val summary: String,
    val edited: String?,
    val exercisesAndSets: String?,
    /** A session's first differing set: its label and this copy's value. */
    val set: Pair<String, String>? = null,
)

/** The oldest waiting conflict, read together with its queue entry so the two always agree. */
data class ShownConflict(
    val conflict: ConflictEntity,
    val pending: OutboxEntity?,
    val total: Int,
    val wording: Wording,
    /** Only a reason answered by a version is stuck without one; a deletion needs none. */
    val unresolvable: Boolean,
    val subtitle: String,
    val local: Side?,
    val server: Side?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ConflictViewModel(
    private val db: RepriseDatabase,
    private val clock: () -> Instant = { Clock.System.now() },
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val locale: Locale = Locale.getDefault(),
) : ViewModel() {
    val state: StateFlow<ShownConflict?> =
        db
            .conflicts()
            .observe()
            .flatMapLatest { all ->
                val first = all.firstOrNull() ?: return@flatMapLatest flowOf(null)
                db.outbox().observe(first.entityType, first.entityId).mapLatest { pending ->
                    shown(first, pending, all.size)
                }
            }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun choose(keepMine: Boolean) {
        val shown = state.value ?: return
        if (busy) return
        error = null
        busy = true
        viewModelScope.launch {
            try {
                resolveConflict(
                    db,
                    shown.conflict.entityType,
                    shown.conflict.entityId,
                    keepMine,
                    clock().toString(),
                    Shown(shown.conflict.raisedAt, shown.pending?.clientUpdatedAt),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A discarded failure would look exactly like success.
                error = COULD_NOT_SAVE
            } finally {
                busy = false
            }
        }
    }

    private suspend fun shown(
        conflict: ConflictEntity,
        pending: OutboxEntity?,
        total: Int,
    ): ShownConflict {
        val type = conflict.entityType
        val local = pending?.payload?.let(::parse) ?: conflict.localPayload?.let(::parse)
        val server = conflict.serverPayload?.let(::parse)
        // The newest local intent: a delete queued after the refusal changes what the choice means.
        val operation =
            if (conflict.reason ==
                "REOPEN_WINDOW_CLOSED"
            ) {
                conflict.operation
            } else {
                pending?.operation ?: conflict.operation
            }
        val wording = wordingFor(conflict.reason, operation, nounFor(type))
        val routine =
            (local ?: server)
                .text("routineId")
                ?.let {
                    db.mirror().get("ROUTINE", it)
                }?.data
                ?.let(::parse)
                .text("name")
        val summary = summaryOf(type, local ?: server, routine)
        // Only a session parses as one; every other type keeps its one-line summary.
        val diff = setDiff(local, server)
        return ShownConflict(
            conflict = conflict,
            pending = pending,
            total = total,
            wording = wording,
            unresolvable = conflict.reason != "DELETED" && conflict.serverVersion == null,
            subtitle =
                if (wording.showLocal &&
                    wording.showServer
                ) {
                    "$summary. Pick the copy to keep; the other is discarded."
                } else {
                    "$summary."
                },
            local =
                Side(
                    summaryOf(type, local, routine),
                    edited(pending?.clientUpdatedAt ?: local.text("clientUpdatedAt")),
                    exercisesAndSets(local),
                    diff?.let { it.label to it.local },
                ).takeIf { wording.showLocal },
            server =
                Side(
                    summaryOf(type, server, routine),
                    edited(server.text("updatedAt")),
                    exercisesAndSets(server),
                    diff?.let { it.label to it.server },
                ).takeIf { wording.showServer },
        )
    }

    /** Both copies read as sessions, exercises named from the catalogue, figures in the account's unit. */
    private suspend fun setDiff(
        local: JsonElement?,
        server: JsonElement?,
    ): SetDiff? {
        val mine = (local as? JsonObject)?.let(::parseMirroredSession) ?: return null
        val theirs = (server as? JsonObject)?.let(::parseMirroredSession) ?: return null
        val names = mutableMapOf<String, String?>()
        for (id in (mine.exercises + theirs.exercises).mapNotNull { it.exerciseId }.distinct()) {
            names[id] =
                db
                    .mirror()
                    .get("EXERCISE", id)
                    ?.data
                    ?.let(::parse)
                    .text("name")
        }
        val unit = Preferences(db.prefs()).unit.first()
        return firstDifferingSet(
            mine,
            theirs,
            { e -> e.exerciseId?.let { names[it] } ?: e.customName ?: "Exercise" },
            unit,
        )
    }

    private fun edited(at: String?): String? {
        val moment = at?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
        val time = moment.toJavaInstant().atZone(zone)
        val today = clock().toJavaInstant().atZone(zone).toLocalDate()
        val format =
            if (time.toLocalDate() == today) {
                DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            } else {
                DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            }
        return "edited " + format.withLocale(locale).format(time)
    }

    private fun parse(text: String): JsonElement? = runCatching { Json.parseToJsonElement(text) }.getOrNull()

    private fun JsonElement?.text(key: String) =
        ((this as? JsonObject)?.get(key) as? JsonPrimitive)
            ?.takeIf {
                it.isString
            }?.content
}

/**
 * Frame 07: the oldest conflict as a modal sheet over whatever screen is open, one at a time. It
 * cannot be swiped or backed away while unresolved: the choice decides which copy of the user's
 * training survives, and leaving it would stall that row's sync.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictSheet(viewModel: ConflictViewModel) {
    val shown by viewModel.state.collectAsStateWithLifecycle()
    val current = shown ?: return
    val sheet =
        rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = {
            it !=
                SheetValue.Hidden
        })
    ModalBottomSheet(
        onDismissRequest = {},
        sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        SheetBody(current, viewModel)
    }
}

@Composable
private fun SheetBody(
    shown: ShownConflict,
    viewModel: ConflictViewModel,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.CallSplit, null, tint = colors.tertiary, modifier = Modifier.size(20.dp))
            Text(
                "1 of ${shown.total} to settle".uppercase(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.tertiary,
            )
        }
        Text(
            shown.wording.headline,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp).semantics { heading() },
        )
        Text(shown.subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(top = 20.dp, bottom = 24.dp),
        ) {
            val differs = shown.local != null && shown.server != null && shown.local != shown.server
            shown.local?.let { CopyCard("Yours", Icons.Rounded.Smartphone, it, chosen = true, differs) }
            shown.server?.let { CopyCard("On the server", Icons.Rounded.Cloud, it, chosen = false, differs) }
        }
        viewModel.error?.let {
            Text(
                it,
                color = colors.error,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
        Choices(shown, viewModel)
    }
}

@Composable
private fun Choices(
    shown: ShownConflict,
    viewModel: ConflictViewModel,
) {
    val enabled = !viewModel.busy
    if (shown.unresolvable) {
        Text(
            "The server's answer was incomplete, so this change has been kept for review rather than applied.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Button(onClick = {
            viewModel.choose(keepMine = true)
        }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Keep for review")
        }
        return
    }
    // Frame 07: the server's answer tonal on the left, yours filled on the right.
    val theirs = shown.wording.choices.filter { !it.keepMine }
    val mine = shown.wording.choices.filter { it.keepMine }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        theirs.forEach { choice ->
            if (mine.isEmpty()) {
                Button(
                    onClick = { viewModel.choose(false) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f).height(56.dp),
                ) {
                    Text(choice.label)
                }
            } else {
                FilledTonalButton(onClick = {
                    viewModel.choose(false)
                }, enabled = enabled, modifier = Modifier.weight(1f).height(56.dp)) {
                    Text(choice.label)
                }
            }
        }
        mine.forEach { choice ->
            Button(
                onClick = { viewModel.choose(true) },
                enabled = enabled,
                modifier = Modifier.weight(1f).height(56.dp),
            ) {
                Text(choice.label)
            }
        }
    }
}

@Composable
private fun CopyCard(
    title: String,
    icon: ImageVector,
    side: Side,
    chosen: Boolean,
    differs: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val border = if (chosen) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .border(border, shape)
                .background(colors.surfaceContainer, shape)
                .padding(16.dp)
                .semantics(mergeDescendants = true) {},
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 4.dp),
        ) {
            Icon(
                icon,
                null,
                tint = if (chosen) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Text(title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            side.edited?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) }
        }
        Fact(side.summary, null, chosen, differs)
        side.set?.let { (label, value) -> Fact(label, value, chosen, differs = true) }
        side.exercisesAndSets?.let { Fact("Exercises · sets", it, chosen, differs) }
    }
}

@Composable
private fun Fact(
    label: String,
    value: String?,
    chosen: Boolean,
    differs: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            // A value that differs between the copies is marked, as frame 07 marks it.
            val mark =
                if (chosen) {
                    colors.primaryContainer to colors.onPrimaryContainer
                } else {
                    colors.secondaryContainer to
                        colors.onSecondaryContainer
                }
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = if (differs) mark.second else colors.onSurface,
                modifier =
                    if (differs) {
                        Modifier.background(mark.first, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp)
                    } else {
                        Modifier
                    },
            )
        }
    }
}
