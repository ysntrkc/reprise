package com.reprise.app.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.account.SignOutDialog
import com.reprise.app.auth.Notice
import com.reprise.app.session.rest.NotificationsOffLine
import com.reprise.app.ui.Overline
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit

/** The PWA's rest choices: Off, then 0:30 to 5:00 in quarter minutes. */
private val REST_CHOICES: List<Int?> = listOf(null) + (30..300 step 15).toList()

private const val DISABLED_ALPHA = 0.38f
private const val RACKS_KEEP_THEIR_UNIT = "Your racks keep their own unit."

private fun restText(seconds: Int?) = seconds?.let { formatClock(it.toDouble()) } ?: "Off"

/** Frame 22. The navigation bar belongs to the shell around it. */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    versionName: String,
    onChangePassword: () -> Unit,
    onSignedOut: () -> Unit,
    /** A More row was tapped; the root decides where each one goes. */
    onOpen: (MoreRow) -> Unit = {},
    /** "· up to date" or "· 0.2.0 available" once the update check knows. */
    versionSuffix: String? = null,
    /** Reopens the update offer. */
    onVersionTap: (() -> Unit)? = null,
    belowTopBar: @Composable () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val logging by viewModel.logging.collectAsStateWithLifecycle()
    val more by viewModel.more.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.observeMore() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "Settings",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.fillMaxWidth().height(64.dp).padding(start = 16.dp, top = 18.dp),
        )
        belowTopBar()
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            state?.let { AccountCard(it, viewModel::syncNow) }
            state?.syncError?.let { reason ->
                Notice(Icons.Rounded.SyncProblem, isError = true) {
                    Text("The last sync did not complete: $reason", style = MaterialTheme.typography.bodyMedium)
                }
            }
            logging?.let { current ->
                UnitsSection(current.unit, state?.online == true, viewModel)
                LoggingSection(current, viewModel)
            }
            MoreSection(more, onOpen)
            AccountRows(
                viewModel,
                listOfNotNull("Version $versionName", versionSuffix).joinToString(" "),
                onVersionTap.takeIf { versionSuffix?.endsWith("available") == true },
                onChangePassword,
                onSignedOut,
            )
        }
    }
    val current = state
    if (viewModel.confirmingSignOut && current != null) {
        SignOutDialog(
            unsent = current.unsent,
            online = current.online,
            busy = viewModel.signOutBusy,
            failure = viewModel.signOutFailure,
            onSync = viewModel::syncBeforeSigningOut,
            onSignOutAnyway = { viewModel.signOutAnyway(onSignedOut) },
            onCancel = viewModel::cancelSignOut,
        )
    }
}

@Composable
private fun AccountCard(
    state: SettingsState,
    onSyncNow: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer, RoundedCornerShape(24.dp))
                .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            state.initial?.let {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape),
                ) {
                    Text(it, color = colors.onSecondaryContainer, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Column(Modifier.weight(1f)) {
                state.name?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                state.email?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.Sync, null, tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(waitingText(state.waiting), style = MaterialTheme.typography.bodyMedium)
                Text(state.lastSynced, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            FilledTonalButton(onClick = onSyncNow, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Text("Sync now")
            }
        }
        if (state.syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun UnitsSection(
    unit: WeightUnit,
    online: Boolean,
    viewModel: SettingsViewModel,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Overline("Weights in", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(WeightUnit.KG to "Kilograms", WeightUnit.LB to "Pounds").forEachIndexed { index, (choice, label) ->
                val selected = choice == unit
                SegmentedButton(
                    selected = selected,
                    onClick = { viewModel.chooseUnit(choice) },
                    // The unit in force stays readable; only a change is held offline or in flight.
                    enabled = selected || (online && !viewModel.savingUnit),
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                ) { Text(label) }
            }
        }
        Text(
            if (online) RACKS_KEEP_THEIR_UNIT else "Changing units needs a connection. $RACKS_KEEP_THEIR_UNIT",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        viewModel.unitError?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
    }
}

@Composable
private fun LoggingSection(
    logging: Logging,
    viewModel: SettingsViewModel,
) {
    Column {
        Overline("Logging", Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
        SwitchRow("Effort fields", "RIR or RPE on the set being logged", logging.effort, viewModel::setEffort)
        RestRow("Rest between sets", logging.rest.betweenSets) { viewModel.setRest(betweenSets = true, seconds = it) }
        RestRow("Rest between exercises", logging.rest.betweenExercises) {
            viewModel.setRest(betweenSets = false, seconds = it)
        }
        SwitchRow(
            "Alert at end of rest",
            "Sound and vibration when the phone is locked",
            logging.alert,
            viewModel::setAlert,
        )
        if (logging.alert) NotificationsOffLine()
    }
}

/** A labelled switch; [enabled] false is drawn at the disabled opacity and cannot be toggled. */
@Composable
internal fun SwitchRow(
    label: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(8.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
}

@Composable
private fun RestRow(
    label: String,
    seconds: Int?,
    onChoose: (Int?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(role = Role.Button) { open = true }
                    .padding(8.dp),
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(restText(seconds), color = colors.onSurfaceVariant)
            Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            REST_CHOICES.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(restText(choice)) },
                    onClick = {
                        open = false
                        onChoose(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun ListRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) = Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(8.dp),
) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    trailing()
}

@Composable
private fun AccountRows(
    viewModel: SettingsViewModel,
    version: String,
    onVersionTap: (() -> Unit)?,
    onChangePassword: () -> Unit,
    onSignedOut: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val known = viewModel.state.collectAsStateWithLifecycle().value != null
    Column {
        HorizontalDivider(color = colors.outlineVariant)
        ListRow(
            Icons.Rounded.Password,
            "Change password",
            Modifier.clickable(role = Role.Button, onClick = onChangePassword),
        ) {
            Icon(Icons.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant)
        }
        // Disabled until the unsent count is known: the immediate path destroys the outbox.
        ListRow(
            Icons.AutoMirrored.Rounded.Logout,
            "Sign out",
            Modifier.clickable(enabled = known && !viewModel.signOutBusy, role = Role.Button) {
                viewModel.requestSignOut(onSignedOut)
            },
        )
        val failure = viewModel.signOutFailure
        if (failure != null && !viewModel.confirmingSignOut) {
            Column(Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive }) {
                Text(failure.message, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                failure.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
            }
        }
        Text(
            version,
            style = MaterialTheme.typography.bodySmall,
            color = if (onVersionTap != null) colors.primary else colors.onSurfaceVariant,
            modifier =
                Modifier
                    .then(
                        if (onVersionTap != null) {
                            Modifier.minimumInteractiveComponentSize().clickable(
                                role = Role.Button,
                                onClick = onVersionTap,
                            )
                        } else {
                            Modifier
                        },
                    ).padding(start = 8.dp, top = 4.dp, end = 8.dp),
        )
    }
}
