package com.reprise.app.update

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

private val RELEASE =
    Release(
        version = "0.2.0",
        notes = "Log workouts in the app: sessions, rest timer on the lock screen, History.",
        apkUrl = "https://example.invalid/reprise-0.2.0.apk",
        apkBytes = 14_200_000,
        sha256 = "0".repeat(64),
    )

/** Frame 08. */
@RunWith(RobolectricTestRunner::class)
class UpdateDialogTest {
    @get:Rule val compose = createComposeRule()

    @get:Rule val folder = TemporaryFolder()
    private var status: UpdateStatus = UpdateStatus.Available(RELEASE)
    private var downloadFails: Exception? = null
    private val installed = mutableListOf<File>()
    private var allowed = true
    private var settingsOpened = 0
    private var installFails: Exception? = null

    private val installer =
        object : Installer {
            override fun canInstall() = allowed

            override fun openInstallSettings() {
                settingsOpened++
            }

            override suspend fun install(apk: File) {
                installFails?.let { throw it }
                installed += apk
            }
        }

    private val viewModel by lazy {
        UpdateViewModel(
            check = { status },
            download = { _, directory ->
                downloadFails?.let { throw it }
                File(directory, "reprise-0.2.0.apk").apply { writeText("ok") }
            },
            installer = installer,
            directory = folder.root,
        )
    }

    private fun show() = compose.setContent { UpdateDialog(viewModel) }

    @Test
    fun should_showTheFrameCopy_when_aNewerReleaseIsOffered() {
        // Given / When
        show()

        // Then
        compose.awaitText("Version 0.2.0 is ready")
        compose
            .onNodeWithText(
                "Log workouts in the app: sessions, rest timer on the lock screen, History.",
            ).assertExists()
        compose
            .onNodeWithText(
                "14.2 MB from GitHub. Android asks you to confirm the install. Your data stays on this phone.",
            ).assertExists()
        compose.onNodeWithText("Later").assertExists()
        assertEquals("· 0.2.0 available", viewModel.versionSuffix)
    }

    @Test
    fun should_showNothing_when_upToDateOrUnknown() {
        for (answer in listOf(UpdateStatus.UpToDate, UpdateStatus.Unknown)) {
            // Given
            status = answer
            val model =
                UpdateViewModel(check = { answer }, download = {
                    _,
                    d,
                    ->
                    d
                }, installer = installer, directory = folder.root)

            // When / Then
            compose.waitForIdle()
            assertEquals(if (answer == UpdateStatus.UpToDate) "· up to date" else null, awaitSuffix(model, answer))
            assertEquals(null, model.offering)
        }
    }

    private fun awaitSuffix(
        model: UpdateViewModel,
        answer: UpdateStatus,
    ): String? {
        compose.await { model.status == answer }
        return model.versionSuffix
    }

    @Test
    fun should_closeAndWaitForTheNextStart_when_laterIsTapped() {
        // Given
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Later").performClick()

        // Then: still known on home, nothing downloaded
        compose.onNodeWithText("Version 0.2.0 is ready").assertDoesNotExist()
        assertEquals("· 0.2.0 available", viewModel.versionSuffix)
        assertEquals(emptyList<File>(), installed)
    }

    @Test
    fun should_downloadVerifyAndHandOver_when_installIsTapped() {
        // Given
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Download and install").performClick()

        // Then
        compose.await { installed.size == 1 }
        compose.await { viewModel.offering == null }
    }

    @Test
    fun should_openTheSettingsFirst_when_installsAreNotAllowed() {
        // Given
        allowed = false
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Download and install").performClick()

        // Then: the dialog stays, for the tap after the permission is granted
        assertEquals(1, settingsOpened)
        assertEquals(emptyList<File>(), installed)
        compose.onNodeWithText("Version 0.2.0 is ready").assertExists()
    }

    @Test
    fun should_sayNothingWasInstalled_when_theChecksumDiffers() {
        // Given
        downloadFails = ChecksumMismatchException()
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Download and install").performClick()

        // Then
        compose.awaitText("The download did not match its checksum, so it was deleted. Nothing was installed.")
        assertEquals(emptyList<File>(), installed)
    }

    @Test
    fun should_sayItCouldNotDownload_when_theNetworkFails() {
        // Given
        downloadFails = IOException("reset")
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Download and install").performClick()

        // Then
        compose.awaitText("Could not download the update. Check your connection and try again.")
    }

    @Test
    fun should_sayItCouldNotInstall_when_AndroidRefusesTheSession() {
        // Given: Android's installer refuses (too many sessions, an OEM restriction)
        installFails = SecurityException("Installs are restricted")
        show()
        compose.awaitText("Version 0.2.0 is ready")

        // When
        compose.onNodeWithText("Download and install").performClick()

        // Then: a line in the dialog, not a crash
        compose.awaitText(INSTALL_FAILED)
    }
}
