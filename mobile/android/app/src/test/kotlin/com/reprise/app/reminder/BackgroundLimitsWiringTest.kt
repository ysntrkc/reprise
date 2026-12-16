package com.reprise.app.reminder

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.reprise.app.MainActivity
import com.reprise.app.RepriseApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowBuild
import kotlin.time.Duration.Companion.hours

/** The application's lifecycle hooks feed [BackgroundLimits], on a Xiaomi-family phone. */
@RunWith(RobolectricTestRunner::class)
class BackgroundLimitsWiringTest {
    private val app = ApplicationProvider.getApplicationContext<RepriseApplication>()

    @Before
    fun xiaomi() = ShadowBuild.setManufacturer("Xiaomi")

    private fun until(done: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!runBlocking { done() } && System.currentTimeMillis() < deadline) Thread.sleep(25)
        assertTrue(runBlocking { done() })
    }

    @Test
    fun should_noteWhenTheAppLeftTheForeground_when_theLastActivityStops() {
        // Given
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // When
            scenario.moveToState(Lifecycle.State.CREATED)

            // Then
            until {
                app.container.prefs.backgroundedAt
                    .first() != null
            }
            assertNotNull(
                runBlocking {
                    app.container.prefs.backgroundedAt
                        .first()
                },
            )
        }
    }

    @Test
    fun should_notJudgeTheStretchAway_when_aSignedOutAppComesToTheFront() {
        // Given: the same silent worker, but nobody is signed in, so no sync was ever due
        val now = app.container.clock()
        runBlocking {
            app.container.prefs.setLastPeriodicSyncAt((now - 2.hours).toEpochMilliseconds())
            app.container.prefs.setBackgroundedAt((now - 1.hours).toEpochMilliseconds())
        }

        // When
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.moveToState(Lifecycle.State.CREATED)
            until {
                app.container.prefs.backgroundedAt
                    .first()!! > (now - 1.hours).toEpochMilliseconds()
            }

            // Then
            assertEquals(
                false,
                runBlocking {
                    app.container.backgroundLimits.showHint
                        .first()
                },
            )
        }
    }
}
