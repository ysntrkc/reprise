package com.reprise.app

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupPolicyTest {
    @Test
    fun should_disableBackup_when_theApplicationManifestIsLoaded() {
        // Given
        val application = RuntimeEnvironment.getApplication()

        // When
        val applicationInfo = application.applicationInfo

        // Then
        assertEquals(0, applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
