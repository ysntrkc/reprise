package com.reprise.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.reprise.app.settings.Preferences
import com.reprise.core.api.model.ReminderResponse
import com.reprise.core.reminder.nextOccurrence
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.DateTimeException
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private const val REMINDER_ALARM_REQUEST = 1

class ReminderScheduler(
    private val context: Context,
    private val prefs: Preferences,
    private val limits: BackgroundLimits = BackgroundLimits(prefs),
    private val clock: () -> Instant,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val pending =
        PendingIntent.getBroadcast(
            context,
            REMINDER_ALARM_REQUEST,
            Intent(context, ReminderReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

    // A receiver holding an old prefs snapshot cannot post or arm an alarm after sign-out cancels.
    private val lock = Mutex()

    suspend fun reschedule(now: Instant = clock()) = lock.withLock { scheduleNext(now) }

    suspend fun onScheduleRead(response: ReminderResponse?) =
        lock.withLock {
            if (prefs.reminderSchedule.first() != response) {
                prefs.setReminderSchedule(response)
                scheduleNext(clock())
            }
        }

    internal suspend fun onAlarm() =
        lock.withLock {
            limits.reminderFired(clock())
            scheduleNext(clock(), post = true)
        }

    internal suspend fun cancel() =
        lock.withLock {
            alarms.cancel(pending)
            cancelReminderNotification(context)
        }

    private suspend fun scheduleNext(
        now: Instant,
        post: Boolean = false,
    ) {
        val at = if (prefs.reminderNotify.first()) prefs.reminderSchedule.first()?.nextAt(now) else null
        limits.reminderArmed(at?.let(Instant::fromEpochMilliseconds))
        if (at == null) {
            alarms.cancel(pending)
            return
        }
        if (post) postReminderNotification(context)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }
}

private fun ReminderResponse.nextAt(now: Instant): Long? {
    if (enabled != true) return null
    val days = daysOfWeek?.takeIf { it.isNotEmpty() } ?: return null
    val time = timeOfDay ?: return null
    val zone = timeZone ?: return null
    return try {
        nextOccurrence(days, time, zone, now.toJavaInstant())?.toEpochMilli()
    } catch (_: DateTimeException) {
        null
    }
}
