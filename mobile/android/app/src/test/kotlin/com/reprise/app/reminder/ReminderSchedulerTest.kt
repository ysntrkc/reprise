package com.reprise.app.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.reprise.app.MainActivity
import com.reprise.app.RepriseApplication
import com.reprise.app.data.db.PrefEntity
import com.reprise.core.api.model.ReminderResponse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLooper
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

@RunWith(RobolectricTestRunner::class)
class ReminderSchedulerTest {
    private val app = RuntimeEnvironment.getApplication() as RepriseApplication
    private val prefs = app.container.prefs
    private val dao = app.container.db.prefs()
    private val scheduler = app.container.reminderScheduler
    private val alarmManager = app.getSystemService(AlarmManager::class.java)!!
    private val alarms = shadowOf(alarmManager)
    private val notificationManager = app.getSystemService(NotificationManager::class.java)!!
    private val notifications = shadowOf(notificationManager)
    private val schedule = ReminderResponse("r1", listOf(1), "18:00", "Europe/Istanbul", true)
    private val monday = Instant.parse("2026-11-30T12:00:00Z")

    @Test
    fun should_setOneInexactWakeupInTheReminderZone_when_bothSwitchesAreOn() =
        runBlocking {
            // Given
            val original = TimeZone.getDefault()
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
            try {
                prefs.setReminderNotify(true)
                prefs.setReminderSchedule(schedule)

                // When
                scheduler.reschedule(monday)
                scheduler.reschedule(monday)

                // Then
                val alarm = alarms.scheduledAlarms.single()
                assertEquals(Instant.parse("2026-11-30T15:00:00Z").toEpochMilliseconds(), alarm.triggerAtMs)
                assertEquals(AlarmManager.RTC_WAKEUP, alarm.getType())
                assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
                assertTrue(alarm.isAllowWhileIdle)
                assertTrue(shadowOf(alarm.pendingIntent()).isImmutable)
            } finally {
                TimeZone.setDefault(original)
            }
        }

    @Test
    fun should_cancelAnExistingAlarm_when_notificationsOrTheScheduleAreOff() =
        runBlocking {
            for (response in listOf(
                schedule,
                schedule.copy(enabled = false),
                schedule.copy(daysOfWeek = emptyList()),
                null,
            )) {
                // Given
                prefs.setReminderNotify(true)
                prefs.setReminderSchedule(schedule)
                scheduler.reschedule(monday)
                assertEquals(1, alarms.scheduledAlarms.size)

                // When
                if (response == schedule) dao.put(PrefEntity("reminderNotify", "anything else"))
                prefs.setReminderSchedule(response)
                scheduler.reschedule(monday)

                // Then
                assertTrue(alarms.scheduledAlarms.isEmpty())
            }
        }

    @Test
    fun should_resetTheAlarm_when_theSystemReportsBootUpdateOrZoneChange() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            assertEquals(
                PackageManager.PERMISSION_GRANTED,
                app.packageManager.checkPermission(Manifest.permission.RECEIVE_BOOT_COMPLETED, app.packageName),
            )
            val expected = nextMonday()
            for (action in listOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIMEZONE_CHANGED,
            )) {
                val intent = Intent(action).setPackage(app.packageName)
                val resolved =
                    app.packageManager
                        .queryBroadcastReceivers(intent, PackageManager.ResolveInfoFlags.of(0))
                        .single { it.activityInfo.name == ReminderRescheduleReceiver::class.java.name }
                assertFalse(resolved.activityInfo.exported)

                // When
                deliver(intent)

                // Then
                val alarm = alarms.scheduledAlarms.single()
                assertEquals(expected, alarm.triggerAtMs)
                alarmManager.cancel(alarm.pendingIntent())
            }
        }

    @Test
    fun should_postTheReminderAndSetTheNextAlarm_when_theAlarmFires() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val expected = nextMonday()
            scheduler.reschedule(Instant.fromEpochMilliseconds(expected) - 8.days)
            val fired = takeAlarm()

            // When
            deliver(fired)

            // Then
            val notification = notifications.allNotifications.single()
            assertEquals("reminders", notification.channelId)
            val channel = notificationManager.getNotificationChannel(notification.channelId)
            assertEquals("Reminders", channel.name.toString())
            assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
            assertEquals("Time to train", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(
                "Open Reprise to start your next session",
                notification.extras.getString(Notification.EXTRA_TEXT),
            )
            assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
            val tap = shadowOf(notification.contentIntent)
            assertTrue(tap.isImmutable)
            assertEquals(MainActivity::class.java.name, tap.savedIntent.component!!.className)
            assertEquals("com.reprise.app.OPEN_TODAY", tap.savedIntent.action)
            assertEquals(expected, alarms.scheduledAlarms.single().triggerAtMs)
        }

    @Test
    fun should_keepTheNextAlarmButSkipPosting_when_notificationPermissionIsDenied() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            scheduler.reschedule(monday)
            val fired = takeAlarm()

            // When
            deliver(fired)

            // Then
            assertTrue(notifications.allNotifications.isEmpty())
            assertEquals(1, alarms.scheduledAlarms.size)
        }

    @Test
    fun should_doNothing_when_aDeliveredAlarmOutlivesThePrefsWipe() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            scheduler.reschedule(monday)
            val fired = takeAlarm()
            prefs.setReminderNotify(false)
            prefs.setReminderSchedule(null)

            // When
            deliver(fired)

            // Then
            assertTrue(notifications.allNotifications.isEmpty())
            assertTrue(alarms.scheduledAlarms.isEmpty())
        }

    @Test
    fun should_storeChangedSchedulesAndLeaveAnUnchangedRowAlone_when_readingTheSchedule() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            val raw = " " + Json.encodeToString(schedule)
            dao.put(PrefEntity("reminderSchedule", raw))

            // When / Then
            scheduler.onScheduleRead(schedule.copy())
            assertEquals(raw, dao.observe("reminderSchedule").first())
            assertTrue(alarms.scheduledAlarms.isEmpty())

            val changed = schedule.copy(daysOfWeek = listOf(2))
            scheduler.onScheduleRead(changed)
            assertEquals(changed, prefs.reminderSchedule.first())
            assertEquals(1, alarms.scheduledAlarms.size)

            scheduler.onScheduleRead(null)
            assertNull(dao.observe("reminderSchedule").first())
            assertTrue(alarms.scheduledAlarms.isEmpty())
        }

    @Test
    fun should_flagBackgroundLimits_when_theAlarmFiresMoreThanTenMinutesLate() =
        runBlocking {
            // Given: an alarm armed for Monday 18:00 Istanbul, delivered 11 minutes after it
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            val due = Instant.fromEpochMilliseconds(nextMonday())
            var now = due - 1.days
            val limits = BackgroundLimits(prefs, "Xiaomi")
            val timed = ReminderScheduler(app, prefs, limits) { now }
            timed.reschedule()
            assertFalse(limits.showHint.first())

            // When
            now = due + 11.minutes
            timed.onAlarm()

            // Then
            assertTrue(limits.showHint.first())
        }

    @Test
    fun should_notFlagBackgroundLimits_when_theAlarmFiresOnTime() =
        runBlocking {
            // Given
            prefs.setReminderNotify(true)
            prefs.setReminderSchedule(schedule)
            val due = Instant.fromEpochMilliseconds(nextMonday())
            var now = due - 1.days
            val limits = BackgroundLimits(prefs, "Xiaomi")
            val timed = ReminderScheduler(app, prefs, limits) { now }
            timed.reschedule()

            // When
            now = due + 2.minutes
            timed.onAlarm()

            // Then
            assertFalse(limits.showHint.first())
        }

    private fun nextMonday(): Long {
        val now =
            app.container
                .clock()
                .toJavaInstant()
                .atZone(ZoneId.of("Europe/Istanbul"))
        val candidate = now.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)).with(LocalTime.of(18, 0))
        return (if (candidate.isAfter(now)) candidate else candidate.plusWeeks(1)).toInstant().toEpochMilli()
    }

    @Suppress("DEPRECATION") // Robolectric exposes the alarm's PendingIntent as a deprecated field.
    private fun ShadowAlarmManager.ScheduledAlarm.pendingIntent() = operation!!

    private fun takeAlarm(): Intent {
        val pending = alarms.scheduledAlarms.single().pendingIntent()
        alarmManager.cancel(pending)
        return shadowOf(pending).savedIntent
    }

    private fun deliver(intent: Intent) {
        var done = false
        val result =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    done = true
                }
            }
        app.sendOrderedBroadcast(intent, null, result, null, 0, null, null)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!done && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(1)
        }
        assertTrue("Broadcast did not finish", done)
    }
}
