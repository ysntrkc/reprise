package com.reprise.app.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import com.reprise.app.auth.await
import com.reprise.app.data.db.stop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.Locale
import kotlin.time.Instant

/** The Reminders screen's rules without the screen: what each edit sends, and what it leaves behind. */
@RunWith(RobolectricTestRunner::class)
class ReminderViewModelTest : ReminderRig() {
    private val route = "/notifications/reminders"
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun deny() = shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun notifyOn() = runBlocking { prefs.setReminderNotify(true) }

    private fun opened(vararg answers: String) {
        answers.forEach { reply(it) }
        viewModel
        awaitRead()
        request("GET", route)
    }

    @Test
    fun should_handTheScheduleItReadToTheScheduler_when_opened() {
        // Given
        reply("[$SERVER_REMINDER]")

        // When
        viewModel
        awaitRead()

        // Then: kept for the alarm, and no alarm while this phone is off
        assertEquals(READ_REMINDER, schedule())
        assertEquals(READ_REMINDER, viewModel.state.value!!.reminder)
        assertTrue(alarms.isEmpty())
        request("GET", route)
    }

    @Test
    fun should_setTheAlarm_when_theScheduleReadIsOnAndThisPhoneIsOn() {
        // Given
        notifyOn()
        reply("[$SERVER_REMINDER]")

        // When
        viewModel
        awaitRead()

        // Then
        assertEquals(1, alarms.size)
    }

    @Test
    fun should_keepTheScheduleAndAlarm_when_browserSubscriptionsAreForbidden() {
        // Given
        grant()
        notifyOn()
        replyBrowsers("""{"code":"FEATURE_DISABLED"}""", 403)

        // When
        opened("[$SERVER_REMINDER]")
        browserRequest()

        // Then
        assertEquals(READ_REMINDER, schedule())
        assertEquals(Instant.parse("2026-11-27T15:00:00Z").toEpochMilliseconds(), alarms.single().triggerAtMs)
        assertTrue(
            viewModel.state.value!!
                .subscriptions
                .isEmpty(),
        )
        assertFalse(viewModel.state.value!!.setupMissing)
    }

    @Test
    fun should_hideBrowsersAndKeepTheAlarm_when_reloadingSubscriptionsFails() {
        // Given
        grant()
        notifyOn()
        replyBrowsers("[$CHROME,$FIREFOX]")
        opened("[$SERVER_REMINDER]")
        awaitState { it.subscriptions.size == 2 }
        browserRequest()
        val trigger = alarms.single().triggerAtMs
        replyBrowsers(status = 204)
        replyBrowsers(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())

        // When
        viewModel.removeBrowser("b1")

        // Then
        browserRequest("DELETE", "$SUBSCRIPTIONS_ROUTE/b1")
        browserRequest()
        awaitState { !it.removingBrowser && it.subscriptions.isEmpty() }
        assertEquals(trigger, alarms.single().triggerAtMs)
        assertEquals(READ_REMINDER, schedule())
        assertEquals(1, requestCount)
    }

    @Test
    fun should_reloadTheListWithoutRescheduling_when_aBrowserIsRemoved() {
        // Given
        grant()
        notifyOn()
        replyBrowsers("[$CHROME,$FIREFOX]")
        opened("[$SERVER_REMINDER]")
        awaitState { it.subscriptions.size == 2 }
        browserRequest()
        val trigger = alarms.single().triggerAtMs
        replyBrowsers(status = 204)
        replyBrowsers("[$FIREFOX]")

        // When
        viewModel.removeBrowser("b1")

        // Then
        browserRequest("DELETE", "$SUBSCRIPTIONS_ROUTE/b1")
        browserRequest()
        awaitState { !it.removingBrowser && it.subscriptions.map { browser -> browser.id } == listOf("b2") }
        assertEquals(1, requestCount)
        assertEquals(trigger, alarms.single().triggerAtMs)
    }

    @Test
    fun should_keepTheListAndShowTheError_when_removalIsRefused() {
        // Given
        replyBrowsers("[$CHROME]")
        opened("[$SERVER_REMINDER]")
        awaitState { it.subscriptions.size == 1 }
        browserRequest()
        replyBrowsers("""{"detail":"Could not remove this browser"}""", 422)

        // When
        viewModel.removeBrowser("b1")

        // Then
        browserRequest("DELETE", "$SUBSCRIPTIONS_ROUTE/b1")
        awaitState { !it.removingBrowser && it.browserFailure == "Could not remove this browser" }
        assertEquals(
            "b1",
            viewModel.state.value!!
                .subscriptions
                .single()
                .id,
        )
    }

    @Test
    fun should_readNothing_when_openedOffline() {
        // Given
        online.value = false

        // When
        viewModel
        awaitState { !it.online }

        // Then
        assertEquals(0, requestCount)
        assertEquals(0, pendingBrowserRequests)
        assertFalse(viewModel.state.value!!.read)
    }

    @Test
    fun should_readWhenTheConnectionReturns_when_openedOffline() {
        // Given
        online.value = false
        viewModel
        awaitState { !it.online }
        reply("[$SERVER_REMINDER]")

        // When
        online.value = true

        // Then
        awaitRead()
        assertEquals(READ_REMINDER, schedule())
    }

    @Test
    fun should_sayRemindersAreNotSetUp_when_anOlderServerAnswersFeatureDisabled() {
        // Given
        reply("""{"code":"FEATURE_DISABLED","detail":"Web Push is not configured"}""", 403)

        // When
        viewModel

        // Then
        awaitState { it.setupMissing }
        assertNull(viewModel.state.value!!.readFailure)
    }

    @Test
    fun should_showTheServersProblem_when_theReadIsRefusedForAnotherReason() {
        // Given
        reply("""{"code":"NOT_FOUND","detail":"No such account"}""", 404)

        // When
        viewModel

        // Then
        awaitState { it.readFailure == "No such account" }
        assertFalse(viewModel.state.value!!.setupMissing)
    }

    @Test
    fun should_patchEnabledAndStopTheAlarm_when_theWeeklySwitchIsTurnedOff() {
        // Given
        notifyOn()
        opened("[$SERVER_REMINDER]", SERVER_REMINDER.replace("true", "false"))
        assertEquals(1, alarms.size)

        // When
        viewModel.setWeekly(false)

        // Then
        awaitState { !it.busy && it.reminder?.enabled == false }
        assertJson("PATCH", "$route/r1", """{"enabled":false}""")
        assertEquals(false, schedule()?.enabled)
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun should_createWithTheDefaultsInTheAccountsZone_when_noReminderExists() {
        // Given
        opened("[]", """{"timezone":"Europe/Istanbul"}""", SERVER_REMINDER)

        // When
        viewModel.setWeekly(true)

        // Then
        awaitState { it.reminder?.id == "r1" }
        request("GET", "/users/me")
        assertJson(
            "POST",
            route,
            """{"daysOfWeek":[1,3,5],"timeOfDay":"18:00","timeZone":"Europe/Istanbul","enabled":true}""",
        )
        assertEquals(READ_REMINDER, schedule())
    }

    @Test
    fun should_fallBackToThePhonesZone_when_theAccountZoneCannotBeRead() {
        // Given
        deviceZone = "Asia/Tokyo"
        opened("[]", """{"detail":"No profile"}""", SERVER_REMINDER.replace("Europe/Istanbul", "Asia/Tokyo"))

        // When
        viewModel.setWeekly(true)

        // Then
        awaitState { it.reminder?.timeZone == "Asia/Tokyo" }
        request("GET", "/users/me")
        assertJson(
            "POST",
            route,
            """{"daysOfWeek":[1,3,5],"timeOfDay":"18:00","timeZone":"Asia/Tokyo","enabled":true}""",
        )
    }

    @Test
    fun should_patchTheDaysInWeekOrder_when_aDayIsPressed() {
        // Given
        notifyOn()
        opened(
            "[$SERVER_REMINDER]",
            SERVER_REMINDER.replace("[1,3,5]", "[1,3]"),
            SERVER_REMINDER.replace("[1,3,5]", "[1,2,3]"),
        )
        assertEquals(Instant.parse("2026-11-27T15:00:00Z").toEpochMilliseconds(), alarms.single().triggerAtMs)

        // When / Then: removing Friday moves the alarm to Monday. Tuesday sorts between the two days.
        viewModel.pressDay(5)
        awaitState { !it.busy && it.reminder?.daysOfWeek == listOf(1, 3) }
        assertJson("PATCH", "$route/r1", """{"daysOfWeek":[1,3]}""")
        assertEquals(Instant.parse("2026-11-30T15:00:00Z").toEpochMilliseconds(), alarms.single().triggerAtMs)
        viewModel.pressDay(2)
        awaitState { !it.busy && it.reminder?.daysOfWeek == listOf(1, 2, 3) }
        assertJson("PATCH", "$route/r1", """{"daysOfWeek":[1,2,3]}""")
    }

    @Test
    fun should_keepTheLastDay_when_itIsPressed() {
        // Given
        opened("[${SERVER_REMINDER.replace("[1,3,5]", "[1]")}]")

        // When
        viewModel.pressDay(1)

        // Then: refused on the phone, nothing sent
        awaitState { it.failure == "Keep at least one day." }
        assertEquals(1, requestCount)
    }

    @Test
    fun should_patchTheTimeOnly_when_anotherTimeIsChosen() {
        // Given
        notifyOn()
        opened("[$SERVER_REMINDER]", SERVER_REMINDER.replace("18:00", "07:05"))

        // When
        viewModel.setTime(18, 0)
        viewModel.setTime(7, 5)

        // Then: the unchanged time sent nothing
        awaitState { !it.busy && it.reminder?.timeOfDay == "07:05" }
        assertJson("PATCH", "$route/r1", """{"timeOfDay":"07:05"}""")
        assertEquals(2, requestCount)
        assertEquals(Instant.parse("2026-11-27T04:05:00Z").toEpochMilliseconds(), alarms.single().triggerAtMs)
    }

    @Test
    fun should_sendAsciiTime_when_thePhoneLocaleUsesOtherDigits() {
        // Given
        opened("[$SERVER_REMINDER]", SERVER_REMINDER.replace("18:00", "07:05"))
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))

            // When
            viewModel.setTime(7, 5)

            // Then
            awaitState { !it.busy && it.reminder?.timeOfDay == "07:05" }
            assertJson("PATCH", "$route/r1", """{"timeOfDay":"07:05"}""")
        } finally {
            Locale.setDefault(original)
        }
    }

    private fun refused(problem: String) {
        reply("[$SERVER_REMINDER]")
        reply(problem, 422)
        reply("[$SERVER_REMINDER]")
        viewModel
        awaitRead()
        request("GET", route)
        viewModel.setWeekly(false)
    }

    @Test
    fun should_showTheServersProblemAndReadAgain_when_aChangeIsRefused() {
        // Given / When
        refused("""{"detail":"Check the reminder schedule"}""")

        // Then: the server's own sentence, and the schedule as the server has it
        awaitState { it.failure == "Check the reminder schedule" && !it.busy }
        assertJson("PATCH", "$route/r1", """{"enabled":false}""")
        request("GET", route)
        assertEquals(READ_REMINDER, schedule())
    }

    @Test
    fun should_showTheFirstFieldMessage_when_theServerNamesTheField() {
        // Given / When
        refused(
            """{"detail":"Validation failed","errors":[{"field":"timeOfDay","message":"Time is not valid"}]}""",
        )

        // Then
        awaitState { it.failure == "Time is not valid" && !it.busy }
    }

    @Test
    fun should_ignoreEdits_when_offline() {
        // Given
        opened("[$SERVER_REMINDER]")
        online.value = false
        awaitState { !it.online }

        // When
        viewModel.setWeekly(false)
        viewModel.pressDay(3)
        viewModel.setTime(7, 0)

        // Then
        assertEquals(1, requestCount)
        assertNull(viewModel.state.value!!.failure)
    }

    @Test
    fun should_turnThisPhoneOnAndSetTheAlarm_when_notificationsAreAllowed() {
        // Given
        grant()
        opened("[$SERVER_REMINDER]")

        // When
        viewModel.setNotify(true) { fail("Allowed, so there is nothing to ask") }

        // Then
        awaitState { it.deviceOn }
        assertTrue(runBlocking { prefs.reminderNotify.first() })
        compose.await { alarms.size == 1 }
    }

    @Test
    fun should_askFirst_when_thePermissionIsMissing() {
        // Given
        deny()
        opened("[$SERVER_REMINDER]")
        var asked = 0

        // When
        viewModel.setNotify(true) { asked++ }

        // Then: nothing is written until the answer comes
        assertEquals(1, asked)
        assertFalse(runBlocking { prefs.reminderNotify.first() })
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun should_turnOnAndSetTheAlarm_when_thePermissionIsGranted() {
        // Given
        grant()
        opened("[$SERVER_REMINDER]")

        // When
        viewModel.permissionAnswered(true)

        // Then
        awaitState { it.deviceOn }
        assertFalse(runBlocking { prefs.reminderPermissionDenied.first() })
        compose.await { alarms.size == 1 }
    }

    @Test
    fun should_showTheBlockedState_when_thePermissionIsRefused() {
        // Given
        deny()
        opened("[$SERVER_REMINDER]")

        // When
        viewModel.permissionAnswered(false)

        // Then: still off, no alarm, and the system will not ask again
        awaitState { it.blocked }
        assertFalse(viewModel.state.value!!.deviceOn)
        assertFalse(runBlocking { prefs.reminderNotify.first() })
        compose.await { runBlocking { prefs.reminderPermissionDenied.first() } }
        assertTrue(alarms.isEmpty())
    }

    @Test
    fun should_leaveTheBlockedState_when_thePermissionIsGrantedLater() {
        // Given
        deny()
        opened("[$SERVER_REMINDER]")
        viewModel.permissionAnswered(false)
        awaitState { it.blocked }

        // When: the user turned them on in the app's notification settings and came back
        grant()
        viewModel.refreshPermission()

        // Then
        awaitState { !it.blocked }
    }

    @Test
    fun should_beBlockedAtOpen_when_theAskWasAnsweredAndThePermissionIsMissing() {
        // Given
        deny()
        runBlocking { prefs.setReminderPermissionDenied(true) }

        // When
        val reopened = newViewModel()

        // Then
        try {
            compose.await { reopened.state.value?.blocked == true }
        } finally {
            reopened.stop()
        }
    }

    @Test
    fun should_allowTheReminderPrompt_when_onlyTheRestExplanationWasDismissed() {
        // Given
        deny()
        runBlocking { prefs.setNotificationsAsked() }

        // When
        opened("[$SERVER_REMINDER]")

        // Then
        assertFalse(viewModel.state.value!!.blocked)
    }

    @Test
    fun should_notBeBlockedAtOpen_when_neverAsked() {
        // Given
        deny()

        // When
        viewModel

        // Then
        awaitState { true }
        assertFalse(viewModel.state.value!!.blocked)
    }

    @Test
    fun should_turnThisPhoneOffAndStopTheAlarm_when_theSwitchIsTurnedOff() {
        // Given
        grant()
        notifyOn()
        opened("[$SERVER_REMINDER]")
        assertEquals(1, alarms.size)

        // When
        viewModel.setNotify(false) { fail("Turning off asks nothing") }

        // Then
        awaitState { !it.deviceOn }
        assertFalse(runBlocking { prefs.reminderNotify.first() })
        compose.await { alarms.isEmpty() }
    }

    @Test
    fun should_postOnTheRemindersChannelAndSaySent_when_aTestIsSent() {
        // Given
        grant()
        notifyOn()
        opened("[$SERVER_REMINDER]")

        // When
        viewModel.sendTest()

        // Then: local, so the server hears nothing
        awaitState { it.testNote == "Sent." }
        val posted = notifications.single()
        assertEquals("reminders", posted.channelId)
        assertEquals(1, requestCount)
    }

    @Test
    fun should_postNothingAndShowTheBlockedState_when_aTestIsSentWithoutThePermission() {
        // Given
        deny()
        opened("[$SERVER_REMINDER]")

        // When
        viewModel.sendTest()

        // Then
        awaitState { it.blocked }
        assertTrue(notifications.isEmpty())
        assertEquals("", viewModel.state.value!!.testNote)
    }
}
