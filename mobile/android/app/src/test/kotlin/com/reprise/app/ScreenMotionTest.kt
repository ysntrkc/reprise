package com.reprise.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

class NavMotionTest {
    @Test
    fun should_fadeThrough_when_theTargetIsATabRoot() {
        // Given / When / Then: every tab root, from a tab or from a detail screen
        Tab.entries.forEach { tab ->
            assertEquals(NavMotion.FADE_THROUGH, navMotion("exercises/{id}", tab.route))
            assertEquals(NavMotion.FADE_THROUGH, navMotion(null, tab.route))
        }
        assertEquals(NavMotion.FADE_THROUGH, navMotion("history", "train"))
        assertEquals(NavMotion.FADE_THROUGH, navMotion("stats/balance", "settings"))
    }

    @Test
    fun should_slide_when_theTargetIsNotATabRoot() {
        // Given / When / Then: detail, tool and auth screens, and an unknown origin
        assertEquals(NavMotion.SLIDE, navMotion("exercises", "exercises/{id}"))
        assertEquals(NavMotion.SLIDE, navMotion("settings", "settings/tokens"))
        assertEquals(NavMotion.SLIDE, navMotion("sign-in", "register"))
        assertEquals(NavMotion.SLIDE, navMotion(null, "stats/balance"))
        assertEquals(NavMotion.SLIDE, navMotion("train", null))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenMotionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun should_drawTheThemeBackground_when_aDestinationDrawsNothing() {
        // Given: a red window behind the host and a destination that draws no background
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme(background = Color.White)) {
                Box(Modifier.size(100.dp).background(Color.Red).testTag(HOST)) {
                    ScreenNavHost(rememberNavController(), "a") { screen("a") { Spacer(Modifier.size(1.dp)) } }
                }
            }
        }

        // When
        val pixel = compose.onNodeWithTag(HOST).captureToImage().toPixelMap()[50, 50]

        // Then: the destination is opaque, so nothing beneath it shows through
        assertEquals(Color.White, pixel)
    }

    @Test
    fun should_shrinkTheLeavingScreenTowardTheRightEdge_when_popping() {
        // Given: a detail screen above Train
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            ScreenNavHost(nav, Tab.TRAIN.route, Modifier.size(200.dp)) {
                screen(Tab.TRAIN.route) { Box(Modifier.fillMaxSize().testTag(Tab.TRAIN.route)) }
                screen(DETAIL) { Box(Modifier.fillMaxSize().testTag(DETAIL)) }
            }
        }
        compose.runOnUiThread { nav.navigate(DETAIL) }
        compose.waitForIdle()

        // When: halfway through going back
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { nav.popBackStack() }
        compose.mainClock.advanceTimeBy(150)

        // Then: the leaving screen is smaller, its right edge held in place
        val bounds = compose.onNodeWithTag(DETAIL).getBoundsInRoot()
        assertEquals(200f, bounds.right.value, 1f)
        assertTrue("left edge ${bounds.left} should have moved in", bounds.left > 4.dp)
        assertTrue("height ${bounds.bottom - bounds.top} should have shrunk", bounds.bottom - bounds.top < 196.dp)
    }

    private companion object {
        const val HOST = "host"
        const val DETAIL = "detail"
    }
}
