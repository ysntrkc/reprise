package com.reprise.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** Every text-on-background pair the 55a frames draw (m3.css), named role on role. */
    private fun pairs(s: ColorScheme) =
        listOf(
            "onPrimary/primary" to (s.onPrimary to s.primary),
            "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
            "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
            "onErrorContainer/errorContainer" to (s.onErrorContainer to s.errorContainer),
            "onSurface/surface" to (s.onSurface to s.surface),
            "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
            "primary/surface" to (s.primary to s.surface),
            "error/surface" to (s.error to s.surface),
            "onSurface/surfaceContainerLow" to (s.onSurface to s.surfaceContainerLow),
            "onSurfaceVariant/surfaceContainerLow" to (s.onSurfaceVariant to s.surfaceContainerLow),
            "onSurface/surfaceContainer" to (s.onSurface to s.surfaceContainer),
            "onSurfaceVariant/surfaceContainer" to (s.onSurfaceVariant to s.surfaceContainer),
            "onSurface/surfaceContainerHigh" to (s.onSurface to s.surfaceContainerHigh),
            "primary/surfaceContainerLow" to (s.primary to s.surfaceContainerLow),
            "primary/surfaceContainerHigh" to (s.primary to s.surfaceContainerHigh),
        )

    private fun assertReadable(scheme: ColorScheme) =
        pairs(scheme).forEach { (name, pair) ->
            val ratio = contrast(pair.first, pair.second)
            assertTrue("$name is %.2f:1".format(ratio), ratio >= 4.5)
        }

    @Test
    fun should_useTheSignalOrange_when_dynamicColourIsOffInTheDark() {
        // Given / When
        val scheme = RepriseDarkColors

        // Then
        assertEquals(Color(0xFFFF5B1A), scheme.primary)
        assertEquals(Color(0xFF1F0700), scheme.onPrimary)
        assertEquals(Color(0xFF1A110E), scheme.surface)
    }

    @Test
    fun should_keepEveryFramePairAt4_5To1_when_theDarkSchemeIsUsed() = assertReadable(RepriseDarkColors)

    @Test
    fun should_useTheSignalTextOrange_when_dynamicColourIsOffInTheLight() {
        // Given / When: the PWA's day theme splits the orange, and M3's primary is also a text colour
        val scheme = RepriseLightColors

        // Then
        assertEquals(Color(0xFFAB3307), scheme.primary)
        assertEquals(Color(0xFFFFFFFF), scheme.onPrimary)
    }

    @Test
    fun should_keepEveryFramePairAt4_5To1_when_theLightSchemeIsUsed() = assertReadable(RepriseLightColors)
}
