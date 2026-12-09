package com.reprise.app.journey

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.reprise.core.formatIsoDay
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DeletionJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "deletion")

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_showTheDeletionDateAcrossTabsAndRemoveIt_when_deletionIsCancelled() {
        rig.launch().use {
            rig.clearDeletionRequest()
            AutoCloseable(rig::clearDeletionRequest).use {
                // Given: the signed-in account is on its data settings.
                rig.signIn(compose)
                rig.openSettings(compose)
                compose.awaitText("Your data and account").performScrollTo().performClick()

                // When: its password is used to confirm the request.
                val password = hasSetTextAction() and hasText("Password")
                compose.waitUntilAtLeastOneExists(password, JOURNEY_TIMEOUT)
                compose.onNode(password).performScrollTo().performTextInput(rig.password)
                compose.awaitText("Delete my account").performScrollTo().performClick()

                // Then: the date persisted on the server is visible on every tab.
                compose.awaitText("Cancel deletion")
                val day = checkNotNull(rig.deletionScheduledFor()).substringBefore('T')
                val banner = "Your account will be deleted on ${formatIsoDay(day)}."
                compose.awaitText(banner).assertIsDisplayed()
                for (tab in listOf("Train", "History", "Exercises", "Settings", "Stats")) {
                    rig.openTab(compose, tab)
                    val notice = compose.awaitText(banner)
                    if (tab == "Settings") notice.performScrollTo()
                    notice.assertIsDisplayed()
                }

                // When: the request is cancelled from Stats.
                compose.awaitText("Cancel deletion").performClick()

                // Then: the banner disappears and the server has no pending deletion.
                compose.waitUntilDoesNotExist(hasText(banner), JOURNEY_TIMEOUT)
                rig.openTab(compose, "Train")
                compose.awaitText("Empty session")
                compose.onNode(hasText(banner)).assertDoesNotExist()
                assertNull(rig.deletionScheduledFor())
            }
        }
    }
}
