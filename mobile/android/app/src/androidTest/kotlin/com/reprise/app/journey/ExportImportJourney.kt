package com.reprise.app.journey

import android.content.ContentValues
import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.UUID

private const val PICKER_LOOKUP_TIMEOUT = 5_000L

@OptIn(ExperimentalTestApi::class)
class ExportImportJourney {
    @get:Rule val compose = createEmptyComposeRule()
    private val rig = JourneyRig(account = "export-import")
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = rig.reset()

    @Test
    fun should_exportSessionsAndImportAStrongFile_when_anUnresolvedNameIsCreated() {
        val suffix = UUID.randomUUID().toString().take(8)
        val exported = "reprise-export-$suffix.csv"
        val imported = "strong-$suffix.csv"
        val exercise = "Journey lift $suffix"
        rig.withFixtures(compose, "/workout-sessions") {
            // Given: a completed session exists on the server and a one-row Strong file is in Downloads.
            val sessionId = rig.seedCompletedSession()

            // executeShellCommand runs no shell: no redirects or -exec, so find the paths, then act on each.
            fun exportPaths() =
                rig.shellOutput("find /sdcard/ -type f -name $exported").lines().filter { it.isNotBlank() }
            AutoCloseable { exportPaths().forEach { rig.shellOutput("rm -f $it") } }.use {
                strongDocument(imported, exercise).use {
                    rig.signIn(compose)
                    rig.openSettings(compose)
                    compose.awaitText("Export and import").performScrollTo().performClick()

                    // When: the default Sessions CSV is exported through Android's CreateDocument picker.
                    compose.awaitText("Download history").performScrollTo().performClick()
                    val filename = pickerNode("filename field") { it.className == "android.widget.EditText" }
                    val args =
                        Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                exported,
                            )
                        }
                    assertTrue(filename.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    pickerNode("Save") { it.isEnabled && it.text?.toString().equals("Save", ignoreCase = true) }.tap()

                    // Then: the saved document has the full CSV header and the seeded session's row.
                    var csv = ""
                    compose.waitUntil(JOURNEY_TIMEOUT) {
                        csv = exportPaths().joinToString("") { rig.shellOutput("cat $it") }
                        sessionId in csv
                    }
                    assertEquals(
                        listOf("session_id", "routine_id", "performed_on"),
                        csv
                            .lineSequence()
                            .first()
                            .removePrefix("\uFEFF")
                            .split(',')
                            .take(3),
                    )

                    // When: the Strong document is opened and the unresolved name is created as a custom exercise.
                    compose.awaitText("Choose a history file").performScrollTo().performClick()
                    openStrongDocument(imported)
                    val strongNotice = hasText("Strong does not record the unit", substring = true)
                    compose.waitUntilAtLeastOneExists(strongNotice, JOURNEY_TIMEOUT)
                    val unresolved = "Choose what to do with every unresolved exercise name."
                    compose.awaitText(unresolved).performScrollTo().assertIsDisplayed()
                    compose.awaitText(exercise).performScrollTo().assertIsDisplayed()
                    compose.awaitText("Import history").assertIsNotEnabled()
                    compose.awaitText("Create as a custom exercise").performScrollTo().performClick()
                    compose.awaitText("Import history").performScrollTo().performClick()

                    // Then: one session is created and its exercise appears in History after the pull.
                    val result = "Created 1 · Updated 0 · Skipped 0. The sessions are in History."
                    compose.awaitText(result).performScrollTo().assertIsDisplayed()
                    rig.openTab(compose, "History")
                    compose.awaitText(exercise).assertIsDisplayed()
                }
            }
        }
    }

    private fun strongDocument(
        filename: String,
        exercise: String,
    ): AutoCloseable {
        val cache = File(context.cacheDir, filename)
        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            val day = LocalDate.now().minusDays(1)
            val header =
                "Date,Workout Name,Duration,Exercise Name,Set Order,Weight,Reps,Distance,Seconds," +
                    "Notes,Workout Notes,RPE"
            cache.writeText("$header\n$day 12:00:00,Strong journey,30m,$exercise,1,40,8,0,0,,,8\n")
            checkNotNull(resolver.openOutputStream(uri)).use { output ->
                cache.inputStream().use { it.copyTo(output) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        } catch (failure: Exception) {
            resolver.delete(uri, null, null)
            throw failure
        } finally {
            cache.delete()
        }
        return AutoCloseable { resolver.delete(uri, null, null) }
    }

    private fun openStrongDocument(filename: String) {
        val namedFile: (AccessibilityNodeInfo) -> Boolean = { it.text?.toString() == filename }
        val file = findPickerNode(PICKER_LOOKUP_TIMEOUT, namedFile)
        if (file != null) {
            file.tap()
            return
        }
        val roots =
            pickerNode("roots drawer toggle") {
                val description = it.contentDescription?.toString()
                description == "Show roots" || description == "Hide roots"
            }
        if (roots.contentDescription?.toString() == "Show roots") {
            roots.tap()
        }
        pickerNode("Downloads or Download") {
            val label = it.text?.toString()
            label == "Downloads" || label == "Download"
        }.tap()
        pickerNode(filename, namedFile).tap()
    }

    private fun AccessibilityNodeInfo.tap() {
        val bounds = Rect().also(::getBoundsInScreen)
        assertTrue("DocumentsUI node has empty bounds: $this", !bounds.isEmpty)
        rig.shellOutput("input tap ${bounds.centerX()} ${bounds.centerY()}")
    }

    private fun pickerNode(
        label: String,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo =
        checkNotNull(findPickerNode(JOURNEY_TIMEOUT, matches)) { "DocumentsUI did not show $label" }

    // UiAutomation is available without adding an AndroidX UiAutomator dependency.
    private fun findPickerNode(
        timeoutMillis: Long,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        try {
            compose.waitUntil(timeoutMillis) {
                val root = automation.rootInActiveWindow
                found = root?.takeIf { it.packageName?.endsWith(".documentsui") == true }?.findNode(matches)
                found != null
            }
        } catch (_: ComposeTimeoutException) {
            return null
        }
        return found
    }

    private fun AccessibilityNodeInfo.findNode(matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        if (isVisibleToUser && matches(this)) {
            this
        } else {
            (0 until childCount).firstNotNullOfOrNull { getChild(it)?.findNode(matches) }
        }
}
