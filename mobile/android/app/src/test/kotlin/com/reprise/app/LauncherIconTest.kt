package com.reprise.app

import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LauncherIconTest {
    @Test
    fun should_showTheMarkOnSignalWithAThemedLayer_when_theLauncherLoadsTheIcon() {
        // Given
        val application = RuntimeEnvironment.getApplication()

        // When
        val icon = application.getDrawable(application.applicationInfo.icon)

        // Then
        assertTrue("the launcher icon must be adaptive, was $icon", icon is AdaptiveIconDrawable)
        icon as AdaptiveIconDrawable
        assertEquals(Color.parseColor("#FF5B1A"), (icon.background as ColorDrawable).color)
        assertNotNull(icon.foreground)
        assertNotNull(icon.monochrome)
    }
}
