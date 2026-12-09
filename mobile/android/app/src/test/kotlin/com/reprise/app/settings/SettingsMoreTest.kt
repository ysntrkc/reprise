package com.reprise.app.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.core.api.model.ReminderResponse
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Frame 11: the More rows, in the PWA's order, each with its one-line detail. */
@RunWith(RobolectricTestRunner::class)
class SettingsMoreTest {
    @get:Rule val compose = createComposeRule()
    private val rig = SettingsRig()
    private val opened = mutableListOf<MoreRow>()

    @After
    fun tearDown() = rig.close()

    private fun show() {
        compose.setContent {
            SettingsScreen(
                viewModel = rig.viewModel,
                versionName = "0.1.0",
                onChangePassword = {},
                onSignedOut = {},
                onOpen = { opened += it },
            )
        }
        compose.await { rig.viewModel.state.value != null && rig.viewModel.logging.value != null }
        compose.await { rig.moreLoads.isNotEmpty() || !rig.online.value }
    }

    private fun row(title: String) =
        compose
            .onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performScrollTo()

    private fun top(title: String) =
        compose
            .onNodeWithText(title)
            .fetchSemanticsNode()
            .positionInRoot.y

    @Test
    fun should_listTheMoreRowsInThePwasOrder_when_opened() {
        // Given / When
        show()

        // Then: the PWA's order, and the account rows stay below
        val titles =
            listOf(
                "Reminders",
                "Places and equipment",
                "Export and import",
                "Your data and account",
                "API tokens",
                "AI assistants",
                "Change password",
                "Sign out",
            )
        compose.onNodeWithText("More", ignoreCase = true).performScrollTo().assertExists()
        assertEquals(titles, titles.sortedBy { top(it) })
    }

    @Test
    fun should_showEachRowsOneLineDetail_when_theyAreKnown() {
        // Given
        rig.counts = MoreCounts(tokens = 1, assistants = 2)

        // When
        show()
        compose.awaitText("1 active")

        // Then
        row("Reminders").assertTextEquals("Reminders", "Off")
        row("Places and equipment").assertTextEquals("Places and equipment", "Where you train · racks and plates")
        row("Export and import").assertTextEquals("Export and import", "CSV, JSON, PDF · bring history in")
        row("Your data and account").assertTextEquals("Your data and account", "Download an archive · delete account")
        row("API tokens").assertTextEquals("API tokens", "1 active")
        row("AI assistants").assertTextEquals("AI assistants", "2 connected")
    }

    @Test
    fun should_describeTheSchedulePhoneKnows_when_aReminderWasRead() {
        // Given
        runBlocking {
            rig.prefs.setReminderSchedule(ReminderResponse("r1", listOf(1, 3, 5), "18:00", "Europe/Istanbul", true))
        }

        // When
        show()

        // Then
        compose.awaitText("Mon · Wed · Fri at 18:00")
        row("Reminders").assertTextEquals("Reminders", "Mon · Wed · Fri at 18:00")
    }

    @Test
    fun should_hideTheCounts_when_offline() {
        // Given
        rig.online.value = false
        rig.counts = MoreCounts(tokens = 1, assistants = 2, pendingInvites = 3)
        rig.admin.value = true

        // When
        show()
        compose.awaitText("Invites")

        // Then: nothing is read, and nothing stale is shown
        row("API tokens").assertTextEquals("API tokens")
        row("AI assistants").assertTextEquals("AI assistants")
        row("Invites").assertTextEquals("Invites", "Admin")
        assertEquals(emptyList<Boolean>(), rig.moreLoads)
    }

    @Test
    fun should_showInvitesLastWithItsBadgeAndPendingCount_when_anAdministrator() {
        // Given
        rig.admin.value = true
        rig.counts = MoreCounts(tokens = 1, assistants = 1, pendingInvites = 2)

        // When
        show()
        compose.awaitText("2 pending")

        // Then
        row("Invites").assertTextEquals("Invites", "Admin", "2 pending")
        val order = listOf("Reminders", "API tokens", "AI assistants", "Invites")
        assertEquals(order, order.sortedBy { top(it) })
        assertTrue(top("Invites") < top("Change password"))
        assertEquals(listOf(true), rig.moreLoads.distinct())
    }

    @Test
    fun should_hideInvites_when_notAnAdministrator() {
        // Given
        rig.counts = MoreCounts(tokens = 1, assistants = 1, pendingInvites = 2)

        // When
        show()

        // Then
        compose.onNodeWithText("Invites").assertDoesNotExist()
        compose.onNodeWithText("Admin").assertDoesNotExist()
        compose.onNodeWithText("2 pending").assertDoesNotExist()
        assertEquals(listOf(false), rig.moreLoads.distinct())
    }

    @Test
    fun should_readAgain_when_theRoleArrives() {
        // Given: the profile read has not answered yet
        show()
        compose.onNodeWithText("Invites").assertDoesNotExist()
        rig.counts = MoreCounts(pendingInvites = 1)

        // When
        rig.admin.value = true

        // Then
        compose.awaitText("1 pending")
    }

    @Test
    fun should_hideThenRefreshThePendingCount_when_theConnectionDropsAndReturns() {
        // Given
        rig.admin.value = true
        rig.counts = MoreCounts(pendingInvites = 2)
        show()
        compose.awaitText("2 pending")

        // When
        rig.online.value = false

        // Then
        compose.await { rig.viewModel.more.value.counts.pendingInvites == null }
        row("Invites").assertTextEquals("Invites", "Admin")
        rig.counts = MoreCounts(pendingInvites = 1)
        rig.online.value = true
        compose.awaitText("1 pending")
    }

    @Test
    fun should_reportTheRowPressed_when_eachRowIsTapped() {
        // Given
        rig.admin.value = true
        show()
        compose.awaitText("Invites")

        // When
        listOf(
            "Reminders",
            "Places and equipment",
            "Export and import",
            "Your data and account",
            "API tokens",
            "AI assistants",
            "Invites",
        ).forEach { row(it).performClick() }

        // Then
        assertEquals(MoreRow.entries.toList(), opened)
    }

    @Test
    fun should_makeEveryRowAtLeast48dpHigh_when_shown() {
        // Given
        rig.admin.value = true
        show()
        compose.awaitText("Invites")

        // When / Then
        listOf("Reminders", "Places and equipment", "Export and import", "Your data and account", "API tokens")
            .plus(listOf("AI assistants", "Invites"))
            .forEach { row(it).assertHeightIsAtLeast(48.dp) }
    }
}
