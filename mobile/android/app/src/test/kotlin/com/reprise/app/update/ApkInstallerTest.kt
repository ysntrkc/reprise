package com.reprise.app.update

import android.content.Intent
import android.content.pm.PackageInstaller
import android.provider.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ApkInstallerTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = RuntimeEnvironment.getApplication()
    private val installer = ApkInstaller(app)

    @Test
    fun should_openTheInstallUnknownAppsSettings_when_thePermissionIsMissing() {
        // Given
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)

        // When
        val allowed = installer.canInstall()
        installer.openInstallSettings()

        // Then: Android's own screen for this one app, never a silent install
        assertEquals(false, allowed)
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, opened.action)
        assertEquals("package:${app.packageName}", opened.dataString)
    }

    @Test
    fun should_handTheFileToThePackageInstaller_when_installing() {
        // Given
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val apk = folder.newFile("reprise-0.2.0.apk").apply { writeText("verified") }

        // When
        runBlocking { installer.install(apk) }

        // Then: one session, for this app, committed
        val sessions = app.packageManager.packageInstaller.allSessions
        assertEquals(1, sessions.size)
        assertEquals(app.packageName, sessions.single().appPackageName)
    }

    @Test
    fun should_askTheUserToConfirm_when_theInstallerNeedsIt() {
        // Given: Android's confirmation screen, handed back through the session's status
        val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")
        val status =
            Intent()
                .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                .putExtra(Intent.EXTRA_INTENT, confirm)

        // When
        InstallResultReceiver().onReceive(app, status)

        // Then
        assertEquals("android.content.pm.action.CONFIRM_INSTALL", shadowOf(app).nextStartedActivity.action)
    }

    @Test
    fun should_startNothing_when_theInstallEndedOtherwise() {
        // Given
        val status = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)

        // When
        InstallResultReceiver().onReceive(app, status)

        // Then
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun should_abandonTheSession_when_theFileCannotBeWritten() {
        // Given: the verified file is gone before the copy
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val missing = java.io.File(folder.root, "reprise-0.2.0.apk")

        // When
        val failure = runCatching { runBlocking { installer.install(missing) } }.exceptionOrNull()

        // Then: no half-written session is left behind
        assertTrue(failure is java.io.IOException)
        assertTrue(
            app.packageManager.packageInstaller.allSessions
                .isEmpty(),
        )
    }
}
