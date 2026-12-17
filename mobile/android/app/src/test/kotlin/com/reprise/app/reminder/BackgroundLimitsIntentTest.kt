package com.reprise.app.reminder

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Spec §8: Open settings tries the MIUI autostart page, then the battery list, then app details. */
@RunWith(RobolectricTestRunner::class)
class BackgroundLimitsIntentTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(app.packageManager)
    private val started get() = shadowOf(app).nextStartedActivity

    private val autostart =
        Intent()
            .setComponent(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity",
                ),
            )
    private val batteryList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
    private val appDetails
        get() =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app.packageName, null))

    private fun resolvable(vararg intents: Intent) =
        intents.forEach {
            packages.addResolveInfoForIntent(
                it,
                ResolveInfo().apply { activityInfo = ActivityInfo().apply { name = "Target" } },
            )
        }

    @Test
    fun should_openTheMiuiAutostartPage_when_itResolves() {
        // Given
        resolvable(autostart, batteryList, appDetails)

        // When
        val opened = openBackgroundLimitsSettings(app)

        // Then
        assertTrue(opened)
        val intent = started
        assertEquals(autostart.component, intent.component)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun should_openTheBatteryOptimisationList_when_autostartDoesNotResolve() {
        // Given
        resolvable(batteryList, appDetails)

        // When
        val opened = openBackgroundLimitsSettings(app)

        // Then
        assertTrue(opened)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, started.action)
    }

    @Test
    fun should_openTheAppDetails_when_neitherSystemPageResolves() {
        // Given
        resolvable(appDetails)

        // When
        val opened = openBackgroundLimitsSettings(app)

        // Then
        assertTrue(opened)
        val intent = started
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:${app.packageName}", intent.dataString)
    }

    @Test
    @Config(sdk = [31])
    fun should_walkTheSameChain_when_thePhoneRunsAndroid12() {
        // Given: ResolveInfoFlags arrived in API 33; minSdk is 31
        resolvable(batteryList, appDetails)

        // When
        val opened = openBackgroundLimitsSettings(app)

        // Then
        assertTrue(opened)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, started.action)
    }

    @Test
    fun should_fallThroughToTheNextStep_when_theAutostartPageRefusesToStart() {
        // Given: some HyperOS builds list the autostart activity but refuse other apps with a SecurityException
        resolvable(autostart, batteryList, appDetails)
        val refusing =
            object : android.content.ContextWrapper(app) {
                override fun startActivity(intent: Intent) {
                    if (intent.component == autostart.component) throw SecurityException("not exported")
                    super.startActivity(intent)
                }
            }

        // When
        val opened = openBackgroundLimitsSettings(refusing)

        // Then
        assertTrue(opened)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, started.action)
    }

    @Test
    fun should_startNothingAndSayNo_when_noStepResolves() {
        // Given: nothing registered

        // When
        val opened = openBackgroundLimitsSettings(app)

        // Then
        assertFalse(opened)
        assertNull(started)
    }

    @Test
    fun should_declareEveryStepInTheManifestQueries_so_resolveActivitySeesThem() {
        // Given: from Android 11 the guard cannot see an activity the manifest does not ask about
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()

        // When / Then
        assertTrue(manifest.contains("<package android:name=\"$MIUI_SECURITY_CENTER\""))
        assertTrue(manifest.contains("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"))
        assertTrue(manifest.contains("android.settings.APPLICATION_DETAILS_SETTINGS"))
    }
}
