package com.reprise.app.reminder

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.auth.Notice
import com.reprise.app.settings.SwitchRow
import com.reprise.app.ui.Overline
import com.reprise.core.api.model.SubscriptionSummaryResponse
import com.reprise.core.reminder.placeOf
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private const val REMINDER_OFFLINE = "$REMINDER_NEEDS_CONNECTION."

@Composable
fun ReminderScreen(
    viewModel: ReminderViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val requestPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), viewModel::permissionAnswered)
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshPermission()
        onPauseOrDispose {}
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Settings")
            }
            Text("Reminders", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        val current = state
        when {
            current == null -> {
                LoadingReminders()
            }

            current.setupMissing && current.online -> {
                Notice(
                    Icons.Rounded.Warning,
                    isError = false,
                    modifier =
                        Modifier.semantics {
                            liveRegion =
                                LiveRegionMode.Polite
                        },
                ) {
                    Text(
                        "Reminders are not set up on this server. Whoever runs it has to switch them on before any can be sent.",
                    )
                }
            }

            current.read || current.reminder != null -> {
                ReminderForm(current, viewModel) {
                    // Below Android 13 the permission is granted at install, so the view model never asks.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            !current.online -> {
                StatusLine(REMINDER_OFFLINE)
            }

            current.readFailure != null -> {
                StatusLine(current.readFailure, error = true)
            }

            else -> {
                LoadingReminders()
            }
        }
    }
}

@Composable
private fun LoadingReminders() {
    CircularProgressIndicator(Modifier.padding(16.dp).semantics { contentDescription = "Loading reminders" })
}

@Composable
private fun ReminderForm(
    state: ReminderState,
    viewModel: ReminderViewModel,
    askPermission: () -> Unit,
) {
    val reminder = state.reminder
    val weekly = reminder?.enabled == true
    val locked = !state.online || !state.read || state.busy
    SwitchRow(
        label = "Weekly reminders",
        detail = if (weekly) "Sent to every phone that has notifications on." else "Nothing is sent while this is off.",
        checked = weekly,
        onChange = viewModel::setWeekly,
        enabled = !locked,
    )
    HorizontalDivider()
    if (state.blocked) NotificationsBlocked()
    SwitchRow(
        label = "Notify this phone",
        detail =
            when {
                state.blocked -> "Not available here"
                state.deviceOn -> "On for this phone"
                else -> "Turning this on asks to allow notifications."
            },
        checked = state.deviceOn,
        onChange = { viewModel.setNotify(it, askPermission) },
        enabled = !state.blocked && !state.busy && (state.deviceOn || (state.online && state.read)),
    )
    if (state.subscriptions.isNotEmpty()) {
        ReminderBrowsers(state, viewModel::removeBrowser)
    }
    BackgroundLimitsRow()
    HorizontalDivider()
    if (weekly && reminder != null) {
        ReminderDays(reminder.daysOfWeek.orEmpty(), !locked, viewModel::pressDay)
        reminder.timeOfDay?.let(::parseTime)?.let { ReminderTime(it, reminder.timeZone, !locked, viewModel::setTime) }
    }
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!state.online) {
            StatusLine(REMINDER_OFFLINE)
            if (weekly) StatusLine("The alarm already set still fires: the phone keeps the last schedule it read.")
        } else {
            (state.failure ?: state.readFailure)?.let { StatusLine(it, error = true) }
        }
        if (state.deviceOn) {
            OutlinedButton(
                onClick = viewModel::sendTest,
                enabled = !locked,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(Icons.Rounded.NotificationsActive, null, Modifier.padding(end = 8.dp))
                Text("Send a test notification")
            }
            if (state.testNote.isNotEmpty()) StatusLine(state.testNote)
        }
        StatusLine("Reminders come to this phone only. Turn them on on each device you want them on.")
    }
}

/** Always here, not only once the hint has shown: it opens the same chain as the Today card. */
@Composable
private fun BackgroundLimitsRow() {
    val context = LocalContext.current
    Surface(
        onClick = { openBackgroundLimitsSettings(context) },
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .heightIn(min = 64.dp)
                .semantics(mergeDescendants = true) { role = Role.Button },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.BatteryAlert, null, tint = MaterialTheme.colorScheme.tertiary)
            Column(Modifier.weight(1f)) {
                Text("Background limits", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Autostart and battery settings",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Rounded.ChevronRight, null)
        }
    }
}

@Composable
private fun ReminderBrowsers(
    state: ReminderState,
    onRemove: (String) -> Unit,
) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Browsers that also get reminders",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        if (state.deviceOn) {
            StatusLine("These browsers get the same reminder too. Remove one to stop getting it twice.")
        }
        state.subscriptions.forEach { browser ->
            ReminderBrowserRow(browser, state.removingBrowser, onRemove)
        }
        state.browserFailure?.let { StatusLine(it, error = true) }
    }
}

@Composable
private fun ReminderBrowserRow(
    browser: SubscriptionSummaryResponse,
    removing: Boolean,
    onRemove: (String) -> Unit,
) {
    val id = browser.id ?: return
    val label = browser.label ?: "Browser"
    val added = browser.createdAt?.let { "Added ${browserDate(it)} · " }.orEmpty()
    val lastSent = browser.lastSuccessAt?.let { "Last sent ${browserDate(it)}" } ?: "Never sent"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                "$added$lastSent",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = { onRemove(id) },
            enabled = !removing,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Remove $label" },
        ) { Text("Remove") }
    }
}

private val BROWSER_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.UK)

private fun browserDate(value: String): String =
    runCatching { BROWSER_DAY.format(Instant.parse(value).atZone(ZoneId.systemDefault())) }.getOrDefault(value)

@Composable
private fun NotificationsBlocked() {
    val context = LocalContext.current
    Notice(
        Icons.Rounded.NotificationsOff,
        isError = false,
        modifier =
            Modifier.semantics {
                liveRegion =
                    LiveRegionMode.Polite
            },
    ) {
        Column {
            Text(
                "Notifications are blocked for Reprise. Turn them on in the app's notification settings, then come back here.",
            )
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Open notification settings") }
        }
    }
}

@Composable
private fun ReminderDays(
    selected: List<Int>,
    enabled: Boolean,
    onToggle: (Int) -> Unit,
) {
    Overline("Days", Modifier.padding(top = 12.dp).semantics { heading() })
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DayOfWeek.entries.forEach { day ->
            DayChip(day, day.value in selected, enabled) { onToggle(day.value) }
        }
    }
}

@Composable
private fun DayChip(
    day: DayOfWeek,
    selected: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(shape)
            .alpha(if (enabled) 1f else 0.6f)
            .background(if (selected) colors.primaryContainer else colors.surface)
            .border(1.dp, if (selected) colors.primary else colors.outline, shape)
            .toggleable(selected, enabled = enabled, role = Role.Button, onValueChange = { onToggle() })
            .semantics { contentDescription = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH) }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH),
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.onPrimaryContainer else colors.onSurface,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderTime(
    time: LocalTime,
    zone: String?,
    enabled: Boolean,
    onTime: (Int, Int) -> Unit,
) {
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    val display = time.format(DateTimeFormatter.ofPattern(pattern, LocalConfiguration.current.locales[0]))
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Time", style = MaterialTheme.typography.bodyLarge)
            zone?.let { StatusLine("${placeOf(it)} time, from your account.") }
        }
        OutlinedButton(
            onClick = { picking = true },
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Reminder time" },
        ) {
            Text(display)
            Icon(Icons.Rounded.ChevronRight, null)
        }
    }
    if (picking) {
        val state = rememberTimePickerState(time.hour, time.minute, is24Hour)
        TimeDialog(
            state,
            onConfirm = { hour, minute ->
                picking = false
                if (enabled) onTime(hour, minute)
            },
            onDismiss = { picking = false },
            enabled = enabled,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(
    state: TimePickerState,
    onConfirm: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
    enabled: Boolean = true,
) {
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose a time") },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(state.hour, state.minute) },
                enabled = enabled,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Set time") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        },
    ) { TimePicker(state) }
}

@Composable
private fun StatusLine(
    text: String,
    error: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) colors.error else colors.onSurfaceVariant,
    )
}
