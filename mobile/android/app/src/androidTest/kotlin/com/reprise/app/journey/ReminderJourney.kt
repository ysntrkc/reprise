package com.reprise.app.journey

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.reprise.core.api.model.ReminderResponse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.Duration
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val REMINDER_BODY = "Open Reprise to start your next session"

@OptIn(ExperimentalTestApi::class)
class ReminderJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "reminder")
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_clearDeletionAndThePostedReminder_when_theRigResets() {
        // Given: a previous journey left a deletion schedule and a reminder on this phone.
        val schedule = "2026-12-25T12:00:00Z"
        runBlocking {
            rig.container.units.changeDeletionSchedule { schedule }
            rig.container.prefs.setReminderNotify(true)
            rig.container.reminderScheduler.onScheduleRead(
                ReminderResponse(daysOfWeek = (1..7).toList(), timeOfDay = "18:00", timeZone = "UTC", enabled = true),
            )
            rig.container.reminderScheduler.onAlarm()
        }
        assertEquals(schedule, rig.container.units.deletionScheduledFor.value)
        compose.waitUntil(JOURNEY_TIMEOUT) { reminderPosted() }

        // When
        rig.reset()

        // Then
        assertNull(rig.container.units.deletionScheduledFor.value)
        compose.waitUntil(JOURNEY_TIMEOUT) { !reminderPosted() }
    }

    @Test
    fun should_postTheWeeklyAlarmAndTheTestNotification_when_thePhoneHasRemindersOn() {
        rig.withFixtures(compose) {
            rig.clearReminders()
            AutoCloseable(::clearReminders).use {
                // Given: notifications are allowed by the rig and the account uses the phone's zone.
                val zone = ZoneId.systemDefault()
                rig.setAccountTimeZone(zone.id)
                notifications.cancelAll()
                rig.signIn(compose)
                rig.openSettings(compose)
                compose.awaitText("Reminders").performScrollTo().performClick()

                // When: a weekly reminder is set at least two minutes ahead and this phone is opted in.
                val weekly = hasText("Weekly reminders") and isEnabled() and isOff()
                compose.waitUntilAtLeastOneExists(weekly, JOURNEY_TIMEOUT)
                compose.onNode(weekly).performClick()
                val timeButton = hasContentDescription("Reminder time") and isEnabled()
                compose.waitUntilAtLeastOneExists(timeButton, JOURNEY_TIMEOUT)
                val now = ZonedDateTime.now(zone)
                val earliest = now.plusMinutes(2)
                val previousTick = earliest.truncatedTo(ChronoUnit.MINUTES).minusMinutes((earliest.minute % 5).toLong())
                val target = if (previousTick.isBefore(earliest)) previousTick.plusMinutes(5) else previousTick
                val weekday = target.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
                val day = hasContentDescription(weekday) and isEnabled()
                if (compose.onAllNodes(day and isOff()).fetchSemanticsNodes().isNotEmpty()) {
                    compose.onNode(day and isOff()).performScrollTo().performClick()
                }
                compose.waitUntilAtLeastOneExists(day and isOn(), JOURNEY_TIMEOUT)
                compose.onNode(timeButton).performScrollTo().performClick()
                setTime(target.toLocalTime())
                val notify = hasText("Notify this phone") and isEnabled() and isOff()
                compose.waitUntilAtLeastOneExists(notify, JOURNEY_TIMEOUT)
                compose.onNode(notify).performScrollTo().performClick()
                compose.awaitText("On for this phone")

                // Then: the server has the chosen schedule and Android delivers the real alarm.
                val saved = rig.reminders().single()
                assertEquals(true, saved["enabled"]?.jsonPrimitive?.boolean)
                assertEquals(zone.id, saved["timeZone"]?.jsonPrimitive?.content)
                assertEquals(
                    target.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)),
                    saved["timeOfDay"]?.jsonPrimitive?.content,
                )
                val weekdays = saved["daysOfWeek"]!!.jsonArray.map { it.jsonPrimitive.int }
                assertTrue(target.dayOfWeek.value in weekdays)
                val alarmTimeout = Duration.between(now, target).plusMinutes(5).toMillis()
                compose.waitUntil(alarmTimeout) { reminderPosted() }

                // When: the scheduled notification is cleared and a test notification is sent.
                notifications.cancelAll()
                compose.waitUntil(JOURNEY_TIMEOUT) { !reminderPosted() }
                compose.awaitText("Send a test notification").performScrollTo().performClick()

                // Then: the UI acknowledges it and the Reminders channel contains a fresh notification.
                compose.awaitText("Sent.").performScrollTo().assertIsDisplayed()
                compose.waitUntil(JOURNEY_TIMEOUT) { reminderPosted() }
            }
        }
    }

    private fun setTime(time: LocalTime) {
        compose.awaitText("Choose a time")
        val hour =
            if (DateFormat.is24HourFormat(context)) {
                "${time.hour} hours"
            } else {
                compose.awaitText(if (time.hour < 12) "AM" else "PM").performClick()
                "${(time.hour + 11) % 12 + 1} o'clock"
            }
        val hourTick = hasContentDescription(hour) and hasClickAction() and !hasContentDescription("Select hour")
        compose.onNode(hourTick).performSemanticsAction(SemanticsActions.OnClick)
        val minuteSelector = hasContentDescription("Select minutes")
        compose.onNode(minuteSelector).performClick()
        compose.waitForIdle()
        // The selector can have the same value description as a dial tick.
        val minuteTick = hasContentDescription("${time.minute} minutes") and hasClickAction() and !minuteSelector
        compose.waitUntilExactlyOneExists(minuteTick, JOURNEY_TIMEOUT)
        compose.onNode(minuteTick).performSemanticsAction(SemanticsActions.OnClick)
        compose.awaitText("Set time").performClick()
    }

    private fun reminderPosted(): Boolean =
        notifications.activeNotifications.any {
            notifications.getNotificationChannel(it.notification.channelId)?.name == "Reminders" &&
                it.notification.extras.getCharSequence(Notification.EXTRA_TEXT) == REMINDER_BODY
        }

    private fun clearReminders() {
        runBlocking {
            rig.container.prefs.setReminderNotify(false)
            rig.container.reminderScheduler.reschedule()
        }
        notifications.cancelAll()
        rig.clearReminders()
    }
}
