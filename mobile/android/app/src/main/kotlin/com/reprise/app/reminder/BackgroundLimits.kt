package com.reprise.app.reminder

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.reprise.app.settings.Preferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.time.Instant

private val SYNC_LAPSE_MS = TimeUnit.MINUTES.toMillis(3 * 15L)
private val REMINDER_LATE_MS = TimeUnit.MINUTES.toMillis(10)
private val XIAOMI_FAMILY = setOf("xiaomi", "redmi", "poco")

internal fun isXiaomiFamily(manufacturer: String) = manufacturer.lowercase(Locale.ROOT) in XIAOMI_FAMILY

/**
 * The periodic sync (every 15 min) is late when more than three periods passed since it last ran or
 * since the app last left the foreground, whichever is later: time spent in the app is not the
 * system's doing. With neither mark known there is nothing to judge.
 */
internal fun syncLapsed(
    lastPeriodicAt: Long?,
    backgroundedAt: Long?,
    now: Long,
): Boolean {
    val since = listOfNotNull(lastPeriodicAt, backgroundedAt).maxOrNull() ?: return false
    return now - since > SYNC_LAPSE_MS
}

internal fun reminderLate(
    dueAt: Long,
    firedAt: Long,
) = firedAt - dueAt > REMINDER_LATE_MS

/**
 * Notices when the system holds background work back, on the phones known to do it (Xiaomi, Redmi,
 * POCO under HyperOS), so Today can offer the one-time hint. Everything it keeps is device-only.
 */
class BackgroundLimits(
    private val prefs: Preferences,
    private val manufacturer: String = Build.MANUFACTURER,
    /** Sync is cancelled at sign-out, so only a signed-in phone can be judged for a silent worker. */
    private val signedIn: suspend () -> Boolean = { true },
) {
    private val applies get() = isXiaomiFamily(manufacturer)

    val showHint: Flow<Boolean> =
        combine(prefs.backgroundThrottled, prefs.backgroundHintDismissed) { throttled, dismissed ->
            applies && throttled && !dismissed
        }

    suspend fun periodicSyncRan(now: Instant) {
        if (applies) prefs.setLastPeriodicSyncAt(now.toEpochMilliseconds())
    }

    suspend fun appBackgrounded(now: Instant) {
        if (applies) prefs.setBackgroundedAt(now.toEpochMilliseconds())
    }

    /** The app came to the front: judge the stretch it was away. */
    suspend fun appForegrounded(now: Instant) {
        if (!applies || !signedIn()) return
        val late =
            syncLapsed(
                prefs.lastPeriodicSyncAt.first(),
                prefs.backgroundedAt.first(),
                now.toEpochMilliseconds(),
            )
        if (late) prefs.setBackgroundThrottled()
    }

    /** The alarm was set for [dueAt], or cleared (null). */
    suspend fun reminderArmed(dueAt: Instant?) {
        if (applies) prefs.setReminderDueAt(dueAt?.toEpochMilliseconds())
    }

    suspend fun reminderFired(now: Instant) {
        if (!applies) return
        val due = prefs.reminderDueAt.first() ?: return
        if (reminderLate(due, now.toEpochMilliseconds())) prefs.setBackgroundThrottled()
    }

    suspend fun dismiss() = prefs.setBackgroundHintDismissed()
}

/**
 * Open the page where the user can lift the phone's background limits: the MIUI autostart list, then
 * the battery-optimisation list, then Reprise's own app details. Each step is tried only if some
 * activity answers it, and a step that resolves but refuses to start (some HyperOS builds do this with
 * the autostart page) falls through to the next. False when none opens.
 */
fun openBackgroundLimitsSettings(context: Context): Boolean {
    val steps =
        listOf(
            Intent().setComponent(ComponentName(MIUI_SECURITY_CENTER, MIUI_AUTOSTART)),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    return steps.any { context.packageManager.answers(it) && context.tryStart(it) }
}

private fun Context.tryStart(intent: Intent) =
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: SecurityException) {
        false
    } catch (_: ActivityNotFoundException) {
        false
    }

// ResolveInfoFlags came with API 33; the app's minimum is 31.
@Suppress("DEPRECATION")
private fun PackageManager.answers(intent: Intent) =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0)) != null
    } else {
        resolveActivity(intent, 0) != null
    }

internal const val MIUI_SECURITY_CENTER = "com.miui.securitycenter"
private const val MIUI_AUTOSTART = "com.miui.permcenter.autostart.AutoStartManagementActivity"
