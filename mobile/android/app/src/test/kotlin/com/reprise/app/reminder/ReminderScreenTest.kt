package com.reprise.app.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Frames 12 and 13: the Reminders screen, state by state. */
@RunWith(RobolectricTestRunner::class)
class ReminderScreenTest : ReminderRig() {
    private val route = "/notifications/reminders"
    private var back = 0
    private val browserHeading = "Browsers that also get reminders"
    private val browserNote = "These browsers get the same reminder too. Remove one to stop getting it twice."

    /** What the system's permission prompt answers; null fails the test if it is asked at all. */
    private var promptAnswer: Boolean? = null
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    @Before
    fun use24HourClock() {
        setClock("24")
    }

    private fun setClock(format: String) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, format)
    }

    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun deny() = shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private val prompt =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry =
                object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(
                        requestCode: Int,
                        contract: ActivityResultContract<I, O>,
                        input: I,
                        options: ActivityOptionsCompat?,
                    ) {
                        assertTrue(contract is ActivityResultContracts.RequestPermission)
                        assertEquals(Manifest.permission.POST_NOTIFICATIONS, input)
                        val answer = checkNotNull(promptAnswer) { "The permission prompt was not expected" }
                        if (answer) grant() else deny()

                        @Suppress("UNCHECKED_CAST")
                        dispatchResult(requestCode, answer as O)
                    }
                }
        }

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides prompt) {
                ReminderScreen(viewModel, onBack = { back++ })
            }
        }
    }

    private fun showRead(vararg answers: String) {
        answers.forEach { reply(it) }
        show()
        awaitRead()
        compose.waitForIdle()
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun switch(label: String) = compose.onNode(hasText(label) and role(Role.Switch))

    private fun day(name: String) = compose.onNodeWithContentDescription(name)

    private fun off(json: String = SERVER_REMINDER) = json.replace("true", "false")

    @Test
    fun should_showTheScheduleAsDrawn_when_weeklyIsOn() {
        // Given / When
        showRead("[$SERVER_REMINDER]")

        // Then: frame 12
        compose.onNodeWithText("Reminders").assertExists()
        compose.onNodeWithContentDescription("Back to Settings").assertExists()
        switch("Weekly reminders").assertIsOn()
        compose.onNodeWithText("Sent to every phone that has notifications on.").assertExists()
        switch("Notify this phone").assertIsOff()
        compose.onNodeWithText("Turning this on asks to allow notifications.").assertExists()
        compose.onNodeWithText("Days", ignoreCase = true).assertExists()
        listOf("Monday", "Wednesday", "Friday").forEach { day(it).assertIsOn() }
        listOf("Tuesday", "Thursday", "Saturday", "Sunday").forEach { day(it).assertIsOff() }
        compose.onNodeWithText("Mon").assertExists()
        compose.onNodeWithText("Time").assertExists()
        compose.onNodeWithText("18:00").assertExists()
        compose.onNodeWithText("Istanbul time, from your account.").assertExists()
        compose
            .onNodeWithText("Reminders come to this phone only. Turn them on on each device you want them on.")
            .assertExists()
        compose.onNodeWithText("Send a test notification").assertDoesNotExist()
    }

    @Test
    fun should_showBrowsersAndRemoveOneImmediately_when_thisPhoneAlsoGetsReminders() {
        // Given
        grant()
        runBlocking { prefs.setReminderNotify(true) }
        replyBrowsers("[$CHROME,$FIREFOX]")
        showRead("[$SERVER_REMINDER]")
        compose.awaitText(browserNote)
        compose.onNodeWithText(browserHeading).assertExists()
        compose.onNodeWithText("Added 3 Nov · Last sent 7 Dec").assertExists()
        compose.onNodeWithText("Added 12 Oct · Never sent").assertExists()
        browserRequest()
        replyBrowsers(status = 204)
        replyBrowsers("[$FIREFOX]")

        // When
        compose
            .onNodeWithContentDescription("Remove Chrome · Android")
            .assertHeightIsAtLeast(48.dp)
            .performScrollTo()
            .performClick()

        // Then
        browserRequest("DELETE", "$SUBSCRIPTIONS_ROUTE/b1")
        browserRequest()
        awaitState { it.subscriptions.size == 1 }
        compose.onNodeWithText("Chrome · Android").assertDoesNotExist()
        compose.onNodeWithText("Firefox · Windows").assertExists()
        compose.onNodeWithText(browserNote).assertExists()
    }

    @Test
    fun should_showBrowsersWithoutTheNote_when_thisPhoneIsOff() {
        // Given / When
        replyBrowsers("[$CHROME]")
        showRead("[$SERVER_REMINDER]")

        // Then
        compose.awaitText(browserHeading)
        compose.onNodeWithText(browserNote).assertDoesNotExist()
    }

    @Test
    fun should_hideTheBrowserSection_when_thisPhoneIsOnAndTheListIsEmpty() {
        // Given
        grant()
        runBlocking { prefs.setReminderNotify(true) }

        // When
        showRead("[$SERVER_REMINDER]")
        browserRequest()

        // Then
        switch("Notify this phone").assertIsOn()
        compose.onNodeWithText(browserHeading).assertDoesNotExist()
        compose.onNodeWithText(browserNote).assertDoesNotExist()
    }

    @Test
    fun should_showOnlyTheTwoSwitches_when_weeklyIsOff() {
        // Given / When
        showRead("[${off()}]")

        // Then: frame 13, Weekly off
        switch("Weekly reminders").assertIsOff()
        compose.onNodeWithText("Nothing is sent while this is off.").assertExists()
        switch("Notify this phone").assertIsOff()
        compose.onNodeWithText("Days", ignoreCase = true).assertDoesNotExist()
        day("Monday").assertDoesNotExist()
        compose.onNodeWithText("Time").assertDoesNotExist()
    }

    @Test
    fun should_treatNoReminderAsOff_when_theAccountHasNone() {
        // Given / When
        showRead("[]")

        // Then
        switch("Weekly reminders").assertIsOff()
        compose.onNodeWithText("Nothing is sent while this is off.").assertExists()
    }

    @Test
    fun should_goBack_when_theArrowIsPressed() {
        // Given
        showRead("[$SERVER_REMINDER]")

        // When
        compose.onNodeWithContentDescription("Back to Settings").performClick()

        // Then
        assertEquals(1, back)
    }

    @Test
    fun should_patchTheDays_when_aChipIsPressed() {
        // Given
        showRead("[$SERVER_REMINDER]", SERVER_REMINDER.replace("[1,3,5]", "[3,5]"))
        request("GET", route)

        // When
        day("Monday").performClick()

        // Then
        compose.await {
            viewModel.state.value
                ?.reminder
                ?.daysOfWeek == listOf(3, 5)
        }
        assertJson("PATCH", "$route/r1", """{"daysOfWeek":[3,5]}""")
        day("Monday").assertIsOff()
    }

    @Test
    fun should_sayKeepAtLeastOneDay_when_theLastDayIsPressed() {
        // Given
        showRead("[${SERVER_REMINDER.replace("[1,3,5]", "[1]")}]")

        // When
        day("Monday").performClick()

        // Then
        compose.awaitText("Keep at least one day.")
        day("Monday").assertIsOn()
        assertEquals(1, requestCount)
    }

    @Test
    fun should_toggleWeekly_when_theSwitchIsPressed() {
        // Given
        showRead("[$SERVER_REMINDER]", off())

        // When
        switch("Weekly reminders").performClick()

        // Then
        compose.awaitText("Nothing is sent while this is off.")
        request("GET", route)
        assertJson("PATCH", "$route/r1", """{"enabled":false}""")
    }

    @Test
    fun should_showTheServersProblem_when_aChangeIsRefused() {
        // Given
        reply("[$SERVER_REMINDER]")
        reply("""{"detail":"Check the reminder schedule"}""", 422)
        reply("[$SERVER_REMINDER]")
        show()
        awaitRead()

        // When
        switch("Weekly reminders").performClick()

        // Then
        compose.awaitText("Check the reminder schedule")
        switch("Weekly reminders").assertIsOn()
    }

    @Test
    fun should_showAmAndPm_when_thePhoneUsesTheTwelveHourClock() {
        // Given
        setClock("12")
        showRead("[$SERVER_REMINDER]")

        // When
        compose.onNodeWithText("6:00 PM").performClick()

        // Then: the picker offers AM and PM, and confirming the same time sends nothing
        compose.awaitText("AM")
        compose.onNodeWithText("PM").assertExists()
        compose.onNodeWithText("Set time").performClick()
        compose.waitForIdle()
        assertEquals(1, requestCount)
    }

    @Test
    fun should_offerNoAmOrPm_when_thePhoneUsesTheTwentyFourHourClock() {
        // Given
        showRead("[$SERVER_REMINDER]")

        // When
        compose.onNodeWithText("18:00").performClick()

        // Then
        compose.awaitText("Set time")
        compose.onNodeWithText("AM").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Set time").assertDoesNotExist()
        assertEquals(1, requestCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun should_handBackTheChosenTime_when_theDialogIsConfirmed() {
        // Given
        var chosen: Pair<Int, Int>? = null
        compose.setContent {
            val state = rememberTimePickerState(18, 0, is24Hour = true)
            TimeDialog(state, onConfirm = { h, m -> chosen = h to m }, onDismiss = {})
            androidx.compose.runtime.LaunchedEffect(Unit) {
                state.hour = 7
                state.minute = 5
            }
        }

        // When
        compose.awaitText("Set time")
        compose.onNodeWithText("Set time").performClick()

        // Then
        assertEquals(7 to 5, chosen)
    }

    @Test
    fun should_askThePermissionAndTurnOn_when_notifyThisPhoneIsPressed() {
        // Given
        deny()
        promptAnswer = true
        showRead("[$SERVER_REMINDER]")

        // When
        switch("Notify this phone").performClick()

        // Then
        compose.awaitText("On for this phone")
        switch("Notify this phone").assertIsOn()
        compose.onNodeWithText("Send a test notification").assertExists()
        compose.await { alarms.size == 1 }
    }

    @Test
    fun should_notAsk_when_thePermissionIsAlreadyGranted() {
        // Given: a prompt would fail the test
        grant()
        showRead("[$SERVER_REMINDER]")

        // When
        switch("Notify this phone").performClick()

        // Then
        compose.awaitText("On for this phone")
    }

    @Test
    fun should_showTheBlockedStateAndOpenTheAppsNotificationSettings_when_thePermissionIsRefused() {
        // Given
        deny()
        promptAnswer = false
        showRead("[$SERVER_REMINDER]")

        // When
        switch("Notify this phone").performClick()

        // Then: frame 13, Notifications refused
        compose.awaitText(
            "Notifications are blocked for Reprise. Turn them on in the app's notification settings, then come back here.",
        )
        compose.onNodeWithText("Not available here").assertExists()
        switch("Notify this phone").assertIsNotEnabled().assertIsOff()
        assertTrue(alarms.isEmpty())
        compose.onNodeWithText("Open notification settings").assertHeightIsAtLeast(48.dp).performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened.action)
        assertEquals(app.packageName, opened.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun should_offerBackgroundLimitsAndOpenTheSettingsChain_when_theRowIsTapped() {
        // Given: only the app's own details page answers, the last step of the chain
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null)),
            ResolveInfo().apply { activityInfo = ActivityInfo().apply { name = "Target" } },
        )
        showRead("[$SERVER_REMINDER]")

        // When
        compose.onNodeWithText("Autostart and battery settings").assertExists()
        compose.onNodeWithText("Background limits").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun should_postATestAndSaySent_when_theTestButtonIsPressed() {
        // Given
        grant()
        runBlocking { prefs.setReminderNotify(true) }
        showRead("[$SERVER_REMINDER]")

        // When
        compose.onNodeWithText("Send a test notification").performClick()

        // Then
        compose.awaitText("Sent.")
        assertEquals("reminders", notifications.single().channelId)
        assertEquals(1, requestCount)
    }

    @Test
    fun should_disableEveryEdit_when_offline() {
        // Given: the schedule the phone last read
        runBlocking { prefs.setReminderSchedule(READ_REMINDER) }
        online.value = false

        // When
        show()
        compose.awaitText("Reminder changes need a connection.")

        // Then: frame 13, Offline
        compose
            .onNodeWithText("The alarm already set still fires: the phone keeps the last schedule it read.")
            .assertExists()
        switch("Weekly reminders").assertIsNotEnabled().assertIsOn()
        listOf("Monday", "Tuesday").forEach { day(it).assertIsNotEnabled() }
        compose.onNodeWithText("18:00").assertIsNotEnabled()
        assertEquals(0, requestCount)
    }

    @Test
    fun should_disableLocalTestAndStillLetThePhoneOptOut_when_offline() {
        // Given
        grant()
        runBlocking {
            prefs.setReminderSchedule(READ_REMINDER)
            prefs.setReminderNotify(true)
        }
        online.value = false

        // When
        show()
        compose.awaitText("Reminder changes need a connection.")

        // Then
        compose.onNodeWithText("Send a test notification").assertIsNotEnabled()
        switch("Notify this phone").assertIsEnabled().performClick()
        compose.await { viewModel.state.value?.deviceOn == false }
        assertTrue(notifications.isEmpty())
    }

    @Test
    fun should_showOnlyTheSentence_when_offlineWithNothingRead() {
        // Given
        online.value = false

        // When
        show()

        // Then
        compose.awaitText("Reminder changes need a connection.")
        compose.onNodeWithText("Weekly reminders").assertDoesNotExist()
    }

    @Test
    fun should_sayRemindersAreNotSetUp_when_anOlderServerRefuses() {
        // Given
        reply("""{"code":"FEATURE_DISABLED","detail":"Web Push is not configured"}""", 403)

        // When
        show()

        // Then: frame 13, Not set up on the server
        compose.awaitText(
            "Reminders are not set up on this server. Whoever runs it has to switch them on before any can be sent.",
        )
        compose.onNodeWithText("Weekly reminders").assertDoesNotExist()
    }

    @Test
    fun should_showTheServersProblem_when_theReadFails() {
        // Given
        reply("""{"code":"NOT_FOUND","detail":"No such account"}""", 404)

        // When
        show()

        // Then
        compose.awaitText("No such account")
    }

    @Test
    fun should_makeEveryControlAtLeast48dp_when_shown() {
        // Given
        grant()
        runBlocking { prefs.setReminderNotify(true) }
        showRead("[$SERVER_REMINDER]")

        // When / Then
        listOf("Weekly reminders", "Notify this phone").forEach { switch(it).assertHeightIsAtLeast(48.dp) }
        listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").forEach {
            day(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).assertIsEnabled()
        }
        compose.onNodeWithText("18:00").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Send a test notification").assertHeightIsAtLeast(48.dp)
        compose
            .onNodeWithContentDescription(
                "Back to Settings",
            ).assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        assertEquals(true, runBlocking { prefs.reminderNotify.first() })
    }
}
