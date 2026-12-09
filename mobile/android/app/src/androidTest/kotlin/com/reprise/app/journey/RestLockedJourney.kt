package com.reprise.app.journey

import android.app.Notification
import android.app.NotificationManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.reprise.app.session.rest.REST_OVER_ID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTestApi::class, ExperimentalUuidApi::class)
class RestLockedJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig()
    private val notifications =
        ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(
            NotificationManager::class.java,
        )

    @Before
    fun setUp() = rig.reset()

    @After
    fun tearDown() = rig.wake()

    private fun restOver(): Notification? =
        notifications.activeNotifications
            .firstOrNull {
                it.id == REST_OVER_ID
            }?.notification

    @Test
    fun should_sayRestIsOver_when_theRestEndsWithThePhoneLocked() {
        val name = "Rest ${Uuid.generateV7().toString().takeLast(6)}"
        rig.launch().use {
            // Given: a routine whose rest between sets is ten seconds, started on the phone
            rig.discardOpenSessions()
            rig.createRoutine(name, listOf(strength("Bench press", 0, 2, 5, 60.0, restSeconds = 10)))
            rig.signIn(compose)
            compose.waitUntilAtLeastOneExists(hasText(name), JOURNEY_TIMEOUT)
            compose.onNodeWithText(name).performScrollTo().performClick()
            compose.waitUntilAtLeastOneExists(hasText("Start $name"), JOURNEY_TIMEOUT)
            compose.onNodeWithText("Start $name").performClick()
            compose.waitUntilAtLeastOneExists(hasText("Log set 1"), JOURNEY_TIMEOUT)

            // When: a set is logged, which starts the rest, and the phone is locked
            compose.onNodeWithText("Log set 1").performClick()
            compose.waitUntilAtLeastOneExists(hasText("Skip"), JOURNEY_TIMEOUT)
            assertNull(restOver())
            rig.lock()

            // Then: the alarm fires at the rest's end and "Rest over" names the next set
            compose.waitUntil(JOURNEY_TIMEOUT) { restOver() != null }
            val alert = restOver()!!
            assertEquals("Rest over", alert.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(
                "Bench press, set 2 · 60 kg × 5",
                alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
        }
    }
}
