package com.reprise.app.session.rest

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.reprise.app.MainActivity
import com.reprise.app.R
import com.reprise.app.reminder.ensureReminderChannel
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.settings.Preferences
import com.reprise.core.session.RestTimer
import com.reprise.core.session.adjust
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlin.time.Instant

const val SESSION_CHANNEL = "session"
const val REST_CHANNEL = "rest"
const val ONGOING_ID = 1
const val REST_OVER_ID = 2

/** Opens the app on this session: the notification's tap, and C11's shortcuts. */
const val EXTRA_SESSION = "com.reprise.app.SESSION"

const val ACTION_ADD_30 = "com.reprise.app.REST_ADD_30"
const val ACTION_STOP = "com.reprise.app.REST_STOP"
const val ACTION_REST_OVER = "com.reprise.app.REST_OVER"
private const val EXTRA_TITLE = "title"
private const val EXTRA_TEXT = "text"

fun openSessionIntent(
    context: Context,
    sessionId: String,
): PendingIntent =
    PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_SESSION, sessionId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

private fun broadcast(
    context: Context,
    action: String,
    receiver: Class<*>,
    extras: Intent.() -> Unit = {},
) = PendingIntent.getBroadcast(
    context,
    action.hashCode(),
    Intent(context, receiver).setAction(action).apply(extras),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** Creates the app's notification channels. Creating them again is a no-op. */
fun ensureChannels(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
        NotificationChannel(SESSION_CHANNEL, "Session in progress", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        },
    )
    // Sound and vibration stay the system's to change, per channel (spec §5.2).
    manager.createNotificationChannel(
        NotificationChannel(
            REST_CHANNEL,
            "Rest over",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { enableVibration(true) },
    )
    ensureReminderChannel(manager)
}

/** Spec §5.3: the routine, the clock and the next set; during a rest a countdown with +30 s and Skip. */
fun ongoingNotification(
    context: Context,
    o: Ongoing,
): Notification {
    val builder =
        Notification
            .Builder(context, SESSION_CHANNEL)
            .setSmallIcon(R.drawable.ic_brand)
            .setSubText(o.routine)
            .setContentTitle(ongoingTitle(o))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_WORKOUT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openSessionIntent(context, o.sessionId))
    if (o.rest != RestState.NONE) builder.setContentText(o.next)
    when (o.rest) {
        RestState.NONE -> {
            builder.setShowWhen(true).setUsesChronometer(true).setWhen(o.startedAtMs)
        }

        RestState.RUNNING -> {
            builder
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(o.restEndsAtMs!!)
        }

        else -> {
            builder.setShowWhen(false)
        }
    }
    if (o.rest != RestState.NONE) {
        val icon = Icon.createWithResource(context, R.drawable.ic_brand)
        builder.addAction(
            Notification.Action
                .Builder(
                    icon,
                    "+30 s",
                    broadcast(context, ACTION_ADD_30, RestActionReceiver::class.java),
                ).build(),
        )
        builder.addAction(
            Notification.Action
                .Builder(
                    icon,
                    if (o.rest ==
                        RestState.OVER
                    ) {
                        "Done"
                    } else {
                        "Skip"
                    },
                    broadcast(context, ACTION_STOP, RestActionReceiver::class.java),
                ).build(),
        )
    }
    return builder.build()
}

/** Frame 13's "Rest over": high importance, so it sounds with the phone locked. */
fun restOverNotification(
    context: Context,
    sessionId: String,
    text: String?,
): Notification =
    Notification
        .Builder(context, REST_CHANNEL)
        .setSmallIcon(R.drawable.ic_brand)
        .setContentTitle("Rest over")
        .setContentText(text)
        .setCategory(Notification.CATEGORY_ALARM)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setAutoCancel(true)
        .setContentIntent(openSessionIntent(context, sessionId))
        .build()

/** The exact alarm at a rest's end; one at a time, moved or cancelled with every rest change. */
class RestAlarm(
    private val context: Context,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    private fun pending(o: Ongoing?) =
        broadcast(context, ACTION_REST_OVER, RestAlarmReceiver::class.java) {
            o?.let {
                putExtra(EXTRA_SESSION, it.sessionId)
                putExtra(EXTRA_TEXT, it.overLine)
                putExtra(EXTRA_TITLE, it.routine)
            }
        }

    fun set(o: Ongoing) {
        val at = o.restEndsAtMs ?: return cancel()
        val intent = pending(o)
        // USE_EXACT_ALARM (API 33+) and SCHEDULE_EXACT_ALARM (31–32, granted at install) both allow this.
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    fun cancel() = alarms.cancel(pending(null))
}

/**
 * Keeps the ongoing notification and the rest alarm in step with the mirror and the rest timer. The
 * app runs [watch] while it lives; a receiver started without the app calls [refresh] once.
 */
class SessionNotifier(
    private val context: Context,
    private val reads: MirrorReads,
    private val prefs: Preferences,
    private val clock: () -> Instant,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val alarm = RestAlarm(context)

    private fun state(): Flow<Pair<Ongoing?, Boolean>> =
        combine(
            combine(
                reads.sessions(),
                reads.exercises(),
                reads.routines(includeArchived = true),
            ) { s, e, r -> Triple(s, e, r) },
            prefs.unit,
            prefs.restTimer,
            prefs.restAlert,
        ) { (sessions, exercises, routines), unit, timer, alert ->
            val names = exercises.items.associate { it.id to it.name }
            ongoingFor(sessions.entries, names, routines, unit, timer, clock().toEpochMilliseconds()) to alert
        }.distinctUntilChanged()

    private fun apply(
        o: Ongoing?,
        alert: Boolean,
    ) {
        // The rest is over and dealt with: its "Rest over" says nothing any more.
        if (o == null || o.rest == RestState.NONE) manager.cancel(REST_OVER_ID)
        if (o == null) {
            // Completed, deleted, or signed out (the wipe takes every draft with it).
            manager.cancel(ONGOING_ID)
            alarm.cancel()
            return
        }
        manager.notify(ONGOING_ID, ongoingNotification(context, o))
        if (alert && o.rest == RestState.RUNNING) alarm.set(o) else alarm.cancel()
    }

    suspend fun watch() {
        ensureChannels(context)
        state().collect { (o, alert) -> apply(o, alert) }
    }

    suspend fun refresh() {
        ensureChannels(context)
        val (o, alert) = state().first()
        apply(o, alert)
    }

    /** The notification's +30 s and Skip/Done, through the same rest rules as the screen. */
    suspend fun act(action: String) {
        val timer: RestTimer = prefs.restTimer.first() ?: return
        val now = clock().toEpochMilliseconds()
        when (action) {
            ACTION_ADD_30 -> prefs.setRestTimer(adjust(timer, 30, now))
            ACTION_STOP -> prefs.setRestTimer(null)
        }
        refresh()
    }

    /** The alarm fired: say so unless the session is on screen, which buzzes itself (spec §5.2). */
    suspend fun restOver(
        sessionId: String,
        text: String?,
        visible: Boolean,
    ) {
        if (!visible) manager.notify(REST_OVER_ID, restOverNotification(context, sessionId, text))
        refresh()
    }

    companion object {
        fun textOf(intent: Intent): String? = intent.getStringExtra(EXTRA_TEXT)
    }
}
