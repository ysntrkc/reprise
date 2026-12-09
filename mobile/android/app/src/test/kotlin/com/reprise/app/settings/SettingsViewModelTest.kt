package com.reprise.app.settings

import com.reprise.app.auth.await
import com.reprise.core.session.RestDefaults
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Settings actions without the screen: the branches a tap cannot reach twice in a row. */
@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {
    // The await helper polls through a compose rule's clock; an empty one is enough.
    @get:Rule val compose =
        androidx.compose.ui.test.junit4.v2
            .createComposeRule()
    private val rig = SettingsRig()

    @After
    fun tearDown() = rig.close()

    private fun loggingKnown() = compose.await { rig.viewModel.logging.value != null }

    @Test
    fun should_ignoreASecondChoice_when_theFirstIsStillOnItsWay() {
        // Given
        rig.unitGate = CompletableDeferred()
        loggingKnown()
        rig.viewModel.chooseUnit(WeightUnit.LB)
        compose.await { rig.viewModel.savingUnit }

        // When
        rig.viewModel.chooseUnit(WeightUnit.LB)

        // Then
        rig.unitGate!!.complete(Unit)
        compose.await { !rig.viewModel.savingUnit }
        assertEquals(listOf(WeightUnit.LB), rig.unitChanges)
    }

    @Test
    fun should_clearTheLastError_when_aNewChoiceSucceeds() {
        // Given
        rig.unitFails = IllegalStateException("No.")
        loggingKnown()
        rig.viewModel.chooseUnit(WeightUnit.LB)
        compose.await { rig.viewModel.unitError == "No." }

        // When
        rig.unitFails = null
        rig.viewModel.chooseUnit(WeightUnit.LB)

        // Then
        compose.await { runBlocking { rig.prefs.unit.first() } == WeightUnit.LB }
        compose.await { !rig.viewModel.savingUnit }
        assertNull(rig.viewModel.unitError)
    }

    @Test
    fun should_sayNeedsAConnection_when_theChangeIsRefusedOffline() {
        // Given: Units refuses before any request
        rig.unitFails = OfflineException("Needs a connection")
        loggingKnown()

        // When
        rig.viewModel.chooseUnit(WeightUnit.LB)

        // Then
        compose.await { rig.viewModel.unitError == "Needs a connection" }
        assertFalse(rig.viewModel.savingUnit)
    }

    @Test
    fun should_keepTheOtherDefault_when_oneRestIsChanged() {
        // Given
        runBlocking { rig.prefs.setRestDefaults(RestDefaults(60, 240)) }
        compose.await {
            rig.viewModel.logging.value
                ?.rest == RestDefaults(60, 240)
        }

        // When
        rig.viewModel.setRest(betweenSets = false, seconds = null)

        // Then
        compose.await { runBlocking { rig.prefs.restDefaults.first() } == RestDefaults(60, null) }
    }

    @Test
    fun should_nameTheAccountByItsEmail_when_theDisplayNameIsBlank() {
        // Given: a blank name would draw an empty title above the email
        rig.meta { it.copy(userDisplayName = "  ", userEmail = "sam@example.com") }

        // When
        compose.await {
            rig.viewModel.state.value
                ?.name != null
        }

        // Then
        assertEquals(
            "sam@example.com",
            rig.viewModel.state.value!!
                .name,
        )
        assertNull(
            rig.viewModel.state.value!!
                .email,
        )
    }
}
