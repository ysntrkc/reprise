package com.reprise.app.settings

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.session.RestDefaults
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frame 22: the account and sync card, units, logging, and the account rows. */
@RunWith(RobolectricTestRunner::class)
class SettingsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val rig = SettingsRig()
    private var changePasswordOpened = 0

    @After
    fun tearDown() = rig.close()

    private fun show(
        versionSuffix: String? = null,
        onVersionTap: (() -> Unit)? = null,
    ) {
        compose.setContent {
            SettingsScreen(
                viewModel = rig.viewModel,
                versionName = "0.1.0",
                onChangePassword = { changePasswordOpened++ },
                onSignedOut = {},
                versionSuffix = versionSuffix,
                onVersionTap = onVersionTap,
            )
        }
        compose.await { rig.viewModel.state.value != null && rig.viewModel.logging.value != null }
    }

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun switch(label: String) = compose.onNode(hasText(label) and role(Role.Switch), useUnmergedTree = false)

    private fun restChoice(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(isPopup()))

    private fun segment(label: String) = compose.onNode(hasText(label) and role(Role.RadioButton))

    private fun restRow(
        label: String,
        value: String,
    ) = compose.onNode(hasText(label) and hasText(value) and role(Role.Button))

    @Test
    fun should_sayTheAlertIsOff_when_notificationsAreRefused() {
        // Given
        org.robolectric.Shadows
            .shadowOf(
                androidx.test.core.app.ApplicationProvider
                    .getApplicationContext<android.content.Context>()
                    .getSystemService(android.app.NotificationManager::class.java),
            ).setNotificationsEnabled(false)

        // When
        show()

        // Then
        compose
            .onNodeWithText("Notifications are off for Reprise, so a rest ends silently when the phone is locked.")
            .performScrollTo()
            .assertExists()
        compose.onNodeWithText("Notification settings").assertExists()
    }

    @Test
    fun should_sayNothingOfNotifications_when_theyAreAllowed() {
        // Given / When
        show()

        // Then
        compose.onNodeWithText("Notification settings").assertDoesNotExist()
    }

    @Test
    fun should_showTheAccountAndHowSyncStands_when_opened() {
        // Given
        rig.queued(2)
        rig.meta {
            it.copy(lastPulledAt = "2026-11-13T14:02:00Z", userDisplayName = "Sam", userEmail = "sam@example.com")
        }

        // When
        show()

        // Then
        compose.awaitText("2 changes waiting")
        compose.onNodeWithText("Settings").assertExists()
        compose.onNodeWithText("Last synced 14:02").assertExists()
        compose.onNodeWithText("Sam").assertExists()
        compose.onNodeWithText("sam@example.com").assertExists()
        compose.onNodeWithText("S").assertExists()
        compose.onNodeWithText("Version 0.1.0").performScrollTo().assertExists()
    }

    @Test
    fun should_showTheEmailOnce_when_noDisplayNameIsKnown() {
        // Given
        rig.meta { it.copy(userEmail = "sam@example.com") }

        // When
        show()

        // Then: the email stands in for the name, not beside a copy of itself
        compose.awaitText("sam@example.com")
        assertEquals(1, compose.onAllNodes(hasText("sam@example.com")).fetchSemanticsNodes().size)
    }

    @Test
    fun should_showTheEmailAsTheName_when_theDisplayNameIsBlank() {
        // Given
        rig.meta { it.copy(userDisplayName = "  ", userEmail = "sam@example.com") }

        // When
        show()

        // Then
        compose.awaitText("sam@example.com")
        assertEquals(1, compose.onAllNodes(hasText("sam@example.com")).fetchSemanticsNodes().size)
        compose.onNodeWithText("S").assertExists()
    }

    @Test
    fun should_followTheQueue_when_aSyncChangesIt() {
        // Given
        rig.queued(1)
        show()
        compose.awaitText("1 change waiting")

        // When
        rig.clearOutbox()

        // Then
        compose.awaitText("No changes waiting")
    }

    @Test
    fun should_sayOfflineNow_when_theNetworkDrops() {
        // Given
        rig.meta { it.copy(lastPulledAt = "2026-11-13T14:02:00Z") }
        show()
        compose.awaitText("Last synced 14:02")

        // When
        rig.online.value = false

        // Then
        compose.awaitText("Last synced 14:02 · offline now")
    }

    @Test
    fun should_enqueueASync_when_syncNowIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithText("Sync now").performClick()

        // Then: through WorkManager, so it waits for a network rather than failing offline
        assertEquals(1, rig.syncRequests)
        assertEquals(0, rig.runs)
    }

    @Test
    fun should_showProgressOnlyWhileASyncRuns_when_oneStartsAndEnds() {
        // Given
        show()
        val bar = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)
        compose.onNode(bar).assertDoesNotExist()

        // When / Then
        rig.syncing.value = true
        compose.await { compose.onAllNodes(bar).fetchSemanticsNodes().isNotEmpty() }
        rig.syncing.value = false
        compose.await { compose.onAllNodes(bar).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_sayWhyTheLastSyncFailed_when_oneDid() {
        // Given
        rig.meta { it.copy(lastSyncError = "Could not reach the server.", lastSyncFailedAt = "2026-11-13T14:00:00Z") }

        // When
        show()

        // Then
        compose.awaitText("The last sync did not complete: Could not reach the server.")
    }

    @Test
    fun should_openChangePassword_when_itsRowIsTapped() {
        // Given
        show()

        // When
        compose.onNodeWithText("Change password").performScrollTo().performClick()

        // Then
        assertEquals(1, changePasswordOpened)
    }

    @Test
    fun should_reopenTheOffer_when_theVersionLineSaysOneIsAvailable() {
        // Given
        var reopened = 0
        show(versionSuffix = "· 0.2.0 available", onVersionTap = { reopened++ })

        // When
        compose.onNodeWithText("Version 0.1.0 · 0.2.0 available").performScrollTo().performClick()

        // Then
        assertEquals(1, reopened)
    }

    @Test
    fun should_checkForAnUpdate_when_theVersionLineIsTappedWhileUpToDate() {
        // Given
        var checked = 0
        show(versionSuffix = "· up to date · check again", onVersionTap = { checked++ })

        // When
        compose.onNodeWithText("Version 0.1.0 · up to date · check again").performScrollTo().performClick()

        // Then
        assertEquals(1, checked)
    }

    @Test
    fun should_changeTheAccountsUnit_when_poundsIsChosenOnline() {
        // Given
        show()
        segment("Kilograms").assertIsSelected()
        compose.onNodeWithText("Your racks keep their own unit.").assertExists()

        // When
        segment("Pounds").performClick()

        // Then
        compose.await { rig.unitChanges == listOf(WeightUnit.LB) }
        compose.await { runCatching { segment("Pounds").assertIsSelected() }.isSuccess }
        segment("Kilograms").assertIsNotSelected()
    }

    @Test
    fun should_notAskTheServer_when_theChosenUnitIsAlreadySet() {
        // Given
        show()

        // When
        segment("Kilograms").performClick()

        // Then
        compose.waitForIdle()
        assertEquals(emptyList<WeightUnit>(), rig.unitChanges)
    }

    @Test
    fun should_sayUnitsNeedAConnection_when_offline() {
        // Given
        rig.online.value = false

        // When
        show()

        // Then: the unit in force stays readable; only the change is refused
        compose.awaitText("Changing units needs a connection. Your racks keep their own unit.")
        segment("Pounds").assertIsNotEnabled()
        segment("Kilograms").assertIsEnabled().assertIsSelected()
    }

    @Test
    fun should_holdBothChoices_when_aChangeIsOnItsWay() {
        // Given
        rig.unitGate = CompletableDeferred()
        show()

        // When
        segment("Pounds").performClick()

        // Then: a second tap cannot race the first
        compose.await { rig.unitChanges.size == 1 }
        compose.await { runCatching { segment("Pounds").assertIsNotEnabled() }.isSuccess }
        rig.unitGate!!.complete(Unit)
        compose.await { runCatching { segment("Kilograms").assertIsEnabled() }.isSuccess }
    }

    @Test
    fun should_sayWhyTheChangeFailed_when_theServerRefusesIt() {
        // Given
        rig.unitFails = IllegalStateException("The server could not save that.")
        show()

        // When
        segment("Pounds").performClick()

        // Then: the unit stays as it was
        compose.awaitText("The server could not save that.")
        segment("Kilograms").assertIsSelected()
    }

    @Test
    fun should_sayCouldNotChangeUnits_when_theFailureHasNoMessage() {
        // Given
        rig.unitFails = IllegalStateException()
        show()

        // When
        segment("Pounds").performClick()

        // Then
        compose.awaitText("Could not change units")
    }

    @Test
    fun should_turnEffortFieldsOn_when_theSwitchIsTapped() {
        // Given: off unless turned on
        show()
        compose.onNodeWithText("RIR or RPE on the set being logged").assertExists()
        switch("Effort fields").assertIsOff()

        // When
        switch("Effort fields").performClick()

        // Then
        compose.await { runBlocking { rig.prefs.effort.first() } }
        compose.await { runCatching { switch("Effort fields").assertIsOn() }.isSuccess }
    }

    @Test
    fun should_turnTheRestAlertOff_when_theSwitchIsTapped() {
        // Given: on unless turned off
        show()
        compose.onNodeWithText("Sound and vibration when the phone is locked").assertExists()
        switch("Alert at end of rest").assertIsOn()

        // When
        switch("Alert at end of rest").performClick()

        // Then
        compose.await { !runBlocking { rig.prefs.restAlert.first() } }
        compose.await { runCatching { switch("Alert at end of rest").assertIsOff() }.isSuccess }
    }

    @Test
    fun should_showTheRestDefaults_when_opened() {
        // Given / When
        show()

        // Then
        restRow("Rest between sets", "2:00").assertExists()
        restRow("Rest between exercises", "3:00").assertExists()
    }

    @Test
    fun should_storeTheChosenRest_when_aLengthIsPicked() {
        // Given
        show()

        // When
        restRow("Rest between sets", "2:00").performClick()
        restChoice("1:30").performClick()

        // Then: only the row picked changes
        compose.await { runBlocking { rig.prefs.restDefaults.first() } == RestDefaults(90, 180) }
        compose.await { runCatching { restRow("Rest between sets", "1:30").assertExists() }.isSuccess }
    }

    @Test
    fun should_turnRestOff_when_offIsPicked() {
        // Given
        show()

        // When
        restRow("Rest between exercises", "3:00").performClick()
        restChoice("Off").performClick()

        // Then
        compose.await { runBlocking { rig.prefs.restDefaults.first() } == RestDefaults(120, null) }
        compose.await { runCatching { restRow("Rest between exercises", "Off").assertExists() }.isSuccess }
    }

    @Test
    fun should_offerOffAndEveryQuarterMinuteFromHalfAMinuteToFive_when_theRestPickerOpens() {
        // Given
        show()

        // When
        restRow("Rest between sets", "2:00").performClick()

        // Then: the PWA's options, Off then 0:30 to 5:00 in 15 s steps
        restChoice("Off").assertExists()
        restChoice("0:30").assertExists()
        restChoice("0:45").assertExists()
        restChoice("5:00").assertExists()
        restChoice("0:15").assertDoesNotExist()
        restChoice("5:15").assertDoesNotExist()
    }
}
