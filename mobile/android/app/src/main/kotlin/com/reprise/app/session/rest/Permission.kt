package com.reprise.app.session.rest

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reprise.app.settings.Preferences
import kotlinx.coroutines.launch

internal fun Context.mayNotify() =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Frame 25's ask, once, the first time a session opens; Android's own prompt follows Continue. */
@Composable
fun NotificationAsk(prefs: Preferences) {
    val context = LocalContext.current
    // Starting true keeps the dialog from flashing up before the stored answer arrives.
    val asked by prefs.notificationsAsked.collectAsStateWithLifecycle(initialValue = true)
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    if (asked || context.mayNotify()) return
    val answer = { scope.launch { prefs.setNotificationsAsked() } }
    AlertDialog(
        onDismissRequest = { answer() },
        icon = { Icon(Icons.Rounded.NotificationsActive, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Know when rest is over") },
        text = {
            Text(
                "Reprise shows your session on the lock screen and sounds when a rest ends, even with the phone " +
                    "in your pocket. Android asks next.",
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    answer()
                    request.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Continue") }
        },
        dismissButton = {
            TextButton(
                onClick = { answer() },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Not now") }
        },
    )
}

/** Settings → Logging: a refusal leaves the timer working, and says what is lost (spec §5.2). */
@Composable
fun NotificationsOffLine() {
    val context = LocalContext.current
    val manager = remember { context.getSystemService(NotificationManager::class.java) }
    var enabled by remember { mutableStateOf(manager.areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        enabled = manager.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    if (enabled) return
    Column(Modifier.heightIn(min = 48.dp)) {
        Text(
            "Notifications are off for Reprise, so a rest ends silently when the phone is locked.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
            modifier = Modifier.heightIn(min = 48.dp),
        ) { Text("Notification settings") }
    }
}
