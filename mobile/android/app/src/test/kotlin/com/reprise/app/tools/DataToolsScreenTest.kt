package com.reprise.app.tools

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class DataToolsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val online = MutableStateFlow(true)
    private val requests = ConcurrentLinkedQueue<Request>()
    private val uploads = ConcurrentLinkedQueue<String>()
    private val replies = ConcurrentLinkedQueue<ResponseBody>()
    private val replyCodes = ConcurrentLinkedQueue<Int>()
    private val pulls = AtomicInteger()
    private val documentUri = Uri.parse("content://reprise.documents/document/history")
    private lateinit var document: File
    private val client =
        ApiClient(
            "https://gym.example/api/v1",
            MemoryTokenStore(StoredTokens("t", "r")),
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    requests.add(request)
                    request.body?.let { body -> uploads.add(Buffer().also(body::writeTo).readUtf8()) }
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(replyCodes.poll() ?: 200)
                        .message("OK")
                        .body(checkNotNull(replies.poll()))
                        .build()
                }.build(),
        )
    private val picker = Picker()

    @Before
    fun registerDocument() {
        document = File(compose.activity.cacheDir, "history-fixture").apply { delete() }
        val provider = TestDocument(document)
        provider.attachInfo(
            compose.activity.applicationContext,
            ProviderInfo().apply {
                authority = "reprise.documents"
                exported = true
            },
        )
        ShadowContentResolver.registerProviderInternal("reprise.documents", provider)
        val resolver = shadowOf(compose.activity.applicationContext.contentResolver)
        resolver.registerInputStreamSupplier(documentUri) { document.inputStream() }
        resolver.registerOutputStreamSupplier(documentUri) { document.outputStream() }
    }

    private fun showExport() =
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                val model = viewModel { ExportImportViewModel(ExportApi(client, online)) { pulls.incrementAndGet() } }
                ExportImportScreen(model, online, onBack = {})
            }
        }

    private fun showArchive() =
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                val model = viewModel { DocumentDownloadViewModel() }
                ArchiveSection(model, ExportApi(client, online), enabled = true)
            }
        }

    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun selectColumn(
        header: String,
        target: String,
    ) {
        compose.onNodeWithContentDescription("Reprise column for $header").performScrollTo().performClick()
        compose.onNode(hasText(target) and hasAnyAncestor(isPopup())).performScrollTo().performClick()
    }

    @Test
    fun should_offerFormatsAndProfiles_when_theResourceChanges() {
        // Given
        showExport()
        compose.onNodeWithText("Profile").assertExists()
        compose.onNodeWithText("PDF").assertExists()

        // When / Then
        click("Measurements")
        compose.onNodeWithText("CSV").assertExists()
        compose.onNodeWithText("JSON").assertExists()
        compose.onNodeWithText("PDF").assertDoesNotExist()
        compose.onNodeWithText("Profile").assertDoesNotExist()
        click("Symptoms")
        compose.onNodeWithText("PDF").assertExists()
        compose.onNodeWithText("Profile").assertDoesNotExist()
        click("Sessions")
        compose.onNodeWithText("Profile").assertExists()
        click("PDF")
        compose.onNodeWithText("Profile").assertDoesNotExist()
    }

    @Test
    fun should_streamHistory_when_theSavePickerReturnsADocument() {
        // Given
        replies.add(CSV.toResponseBody())
        picker.answer = documentUri
        showExport()

        // When
        compose
            .onNodeWithText("Download history")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Then
        compose.await { document.takeIf(File::exists)?.readText() == CSV }
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.intent.action)
        assertEquals("text/csv", picker.intent.type)
        assertEquals("reprise-sessions.csv", picker.intent.getStringExtra(Intent.EXTRA_TITLE))
        assertArrayEquals(CSV.toByteArray(), document.readBytes())
        assertEquals("format=CSV&profile=FULL", requests.single().url.encodedQuery)
    }

    @Test
    @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun should_sendOnlyThePickedDatesAndProfile_when_exportingSessions() {
        // Given
        replies.add(CSV.toResponseBody())
        picker.answer = documentUri
        showExport()

        // When
        click("Summary")
        pickDate("From", "01122026")
        pickDate("To", "02222026")
        compose.onNodeWithContentDescription("Clear From date").performScrollTo().performClick()
        click("Download history")

        // Then
        compose.await { requests.isNotEmpty() && document.length() > 0 }
        assertEquals("format=CSV&profile=SUMMARY&to=2026-02-22", requests.single().url.encodedQuery)
    }

    private fun pickDate(
        label: String,
        typed: String,
    ) {
        click(label)
        compose.awaitText("OK")
        compose.onNodeWithContentDescription("Switch to text input mode").performClick()
        compose.onNode(hasSetTextAction()).performTextInput(typed)
        compose.onNodeWithText("OK").performClick()
    }

    @Test
    fun should_downloadEachTemplate_when_itsPickerReturnsADocument() {
        // Given
        picker.answer = documentUri
        showExport()

        // When / Then
        for ((format, mime) in listOf("CSV" to "text/csv", "JSON" to "application/json")) {
            replies.add(format.toResponseBody())
            click("Download $format template")
            compose.await { document.takeIf(File::exists)?.readText() == format }
            assertEquals(mime, picker.intent.type)
            assertEquals(
                "reprise-session-template.${format.lowercase()}",
                picker.intent.getStringExtra(Intent.EXTRA_TITLE),
            )
            assertEquals("/api/v1/export/sessions/template", requests.last().url.encodedPath)
            assertEquals(format.lowercase(), requests.last().url.queryParameter("format"))
        }
    }

    @Test
    fun should_streamTheArchive_when_theSavePickerReturnsADocument() {
        // Given
        val zip = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0, -1)
        replies.add(zip.toResponseBody())
        picker.answer = documentUri
        showArchive()

        // When
        compose.onNodeWithText("Download all my data").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.await { document.length() == zip.size.toLong() }
        assertArrayEquals(zip, document.readBytes())
        assertEquals("/api/v1/export/archive", requests.single().url.encodedPath)
    }

    @Test
    fun should_deleteThePartialDocument_when_historyDownloadBreaks() {
        // Given
        replies.add(brokenBody())
        picker.answer = documentUri
        showExport()

        // When
        click("Download history")

        // Then
        compose.awaitText("The download did not complete: the connection was lost.")
        assertFalse(document.exists())
    }

    @Test
    fun should_explainNothingWasSaved_when_anArchiveDownloadBreaks() {
        // Given
        replies.add(brokenBody())
        picker.answer = documentUri
        showArchive()

        // When
        compose.onNodeWithText("Download all my data").performClick()

        // Then
        compose.awaitText("The download did not complete: the connection was lost. Nothing was saved.")
        assertEquals("application/zip", picker.intent.type)
        assertEquals("reprise-archive.zip", picker.intent.getStringExtra(Intent.EXTRA_TITLE))
        assertFalse(document.exists())
    }

    @Test
    fun should_doNothing_when_thePickerIsCancelled() {
        // Given
        showExport()

        // When
        click("Download history")
        click("Choose a history file")

        // Then
        compose.waitForIdle()
        assertTrue(requests.isEmpty())
        assertFalse(document.exists())
    }

    @Test
    fun should_renderThePreviewAndSendEachDecision_when_confirmed() {
        // Given
        document.writeText(CSV)
        picker.answer = documentUri
        replies.add(PREVIEW.toResponseBody())
        replies.add("""{"created":38,"updated":0,"skipped":1}""".toResponseBody())
        showExport()

        // When
        click("Choose a history file")

        // Then
        compose.awaitText("STRONG file · 214 rows")
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.action)
        assertArrayEquals(
            arrayOf("text/csv", "text/comma-separated-values", "application/json", "text/plain"),
            picker.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
        )
        compose.onNodeWithText("strong_workouts.csv").assertExists()
        compose.onNodeWithText("Mapped columns: Date, Reps").assertExists()
        compose.onNodeWithText("Ignored columns: Notes").assertExists()
        compose.onNodeWithText("Problems found").assertExists()
        compose.onNodeWithText("Line 87: Reps must be a whole number").assertExists()
        compose.onNodeWithText("Import history").assertIsNotEnabled()
        compose
            .onNodeWithContentDescription("Link Bench to Bench press")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.onNodeWithContentDescription("Create Press as a custom exercise").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Skip Row").performScrollTo().performClick()
        click("Import history")
        compose.awaitText("Created 38 · Updated 0 · Skipped 1. The sessions are in History.")
        assertEquals(1, pulls.get())
        compose.onNodeWithText("Edit column map").assertDoesNotExist()
        assertTrue(uploads.first().contains("filename=\"strong_workouts.csv\""))
        assertTrue(uploads.first().contains(CSV))
        assertEquals(
            """{"rows":[{"exerciseName":"Bench","reps":5}],"decisions":[{"name":"Bench","action":"LINK","exerciseId":"e1"},{"name":"Press","action":"CREATE"},{"name":"Row","action":"SKIP"}]}""",
            uploads.last(),
        )
    }

    @Test
    @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun should_showTheMapStepInsteadOfConfirmation_when_theAutoMapIsIncomplete() {
        // Given
        document.writeText(GENERIC_CSV)
        picker.answer = documentUri
        replies.add(GENERIC_PREVIEW.toResponseBody())
        showExport()

        // When
        click("Choose a history file")

        // Then
        compose.awaitText("Map CSV columns")
        compose.onNodeWithText("strong_workouts.csv").assertExists()
        compose.onNodeWithText("Generic CSV · 4 columns").assertExists()
        compose.onNodeWithText("Back squat").assertExists()
        compose
            .onNodeWithContentDescription("Reprise column for Day")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Date"))
        compose.onNodeWithText("Preview").assertHeightIsAtLeast(48.dp).assertIsNotEnabled()
        compose.onNodeWithText("Import history").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun should_offerEditingTheAutoMap_when_theGenericFileHasAPreview() {
        // Given
        document.writeText(GENERIC_CSV)
        picker.answer = documentUri
        replies.add(MAPPED_PREVIEW.toResponseBody())
        showExport()
        click("Choose a history file")
        compose.awaitText("GENERIC file · 1 rows")
        compose.onNodeWithText("Import history").assertIsEnabled()

        // When
        click("Edit column map")

        // Then
        compose.awaitText("Map CSV columns")
        compose.onNodeWithContentDescription("Reprise column for Lift").assertTextEquals("Exercise name")
        compose.onNodeWithText("Ready to preview.").assertExists()
        compose.onNodeWithText("Preview").assertIsEnabled()
        compose.onNodeWithText("Import history").assertDoesNotExist()
        assertEquals(1, requests.size)
    }

    @Test
    @Config(qualifiers = "en-rUS-w412dp-h915dp-xxhdpi")
    fun should_startFresh_when_theSameFileIsChosenAfterAbandoningTheMap() {
        // Given
        document.writeText(GENERIC_CSV)
        picker.answer = documentUri
        replies.add(GENERIC_PREVIEW.toResponseBody())
        replies.add(GENERIC_PREVIEW.toResponseBody())
        showExport()
        click("Summary")
        click("Choose a history file")
        compose.awaitText("Map CSV columns")
        selectColumn("Lift", "Exercise name")

        // When
        click("Choose another file")
        compose.onNodeWithText("Map CSV columns").assertDoesNotExist()
        compose.onNodeWithText("Summary").assertIsSelected()
        click("Choose a history file")

        // Then
        compose.awaitText("Map CSV columns")
        compose.onNodeWithContentDescription("Reprise column for Lift").assertTextEquals("Choose column")
        compose.onNodeWithText("Preview").assertIsNotEnabled()
        assertEquals(2, requests.size)
        assertTrue(uploads.none { it.contains("name=\"columnMap\"") })
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-xxhdpi")
    fun should_revealTheNewPreview_when_theColumnMapIsAccepted() {
        // Given
        document.writeText(GENERIC_CSV)
        picker.answer = documentUri
        replies.add(GENERIC_PREVIEW.toResponseBody())
        replies.add(MAPPED_PREVIEW.toResponseBody())
        showExport()
        click("Choose a history file")
        compose.awaitText("Map CSV columns")

        // When / Then: a duplicate names both headers without posting.
        selectColumn("Lift", "Date")
        compose
            .onNodeWithText(
                "Use different Reprise columns for Day and Lift. Still needed: an exercise name.",
            ).assertExists()
        compose.onNodeWithText("Preview").assertIsNotEnabled()
        assertEquals(1, requests.size)

        // When: correct the map and post it, with one deliberately ignored column.
        selectColumn("Lift", "Exercise name")
        selectColumn("Times", "Ignore")
        compose.onNodeWithText("Preview").assertIsEnabled().performClick()

        // Then: the preview doesn't write anything; it presents the new rows for confirmation.
        compose.awaitText("GENERIC file · 1 rows")
        compose.onNodeWithText("GENERIC file · 1 rows").assertIsDisplayed()
        compose.onNodeWithText("Import history").assertIsEnabled()
        compose.onNodeWithText("Map CSV columns").assertDoesNotExist()
        assertEquals(List(2) { "/api/v1/import/sessions" }, requests.map { it.url.encodedPath })
        assertTrue(uploads.first().contains(GENERIC_CSV))
        assertTrue(uploads.last().contains(GENERIC_CSV))
        assertTrue(
            uploads.last().contains(
                """{"Day":"performed_on","Lift":"exercise_name","Kilos":"weight_kg","Times":"ignore"}""",
            ),
        )
        assertEquals(0, pulls.get())
    }

    @Test
    @Config(qualifiers = "en-rUS-w360dp-h640dp-xxhdpi")
    fun should_showTheRefusalWithoutLosingChoices_when_mappedPreviewFails() {
        // Given
        val extraColumns = (1..5).map { "Extra $it" }
        val (header, row) = GENERIC_CSV.lines()
        document.writeText("$header,${extraColumns.joinToString(",")}\n$row${",".repeat(extraColumns.size)}\n")
        picker.answer = documentUri
        val extraHints =
            extraColumns.joinToString(",", prefix = ",") {
                """{"header":"$it","samples":[],"mappedColumn":null}"""
            }
        replies.add((GENERIC_PREVIEW.substringBeforeLast("]}") + extraHints + "]}").toResponseBody())
        showExport()
        click("Choose a history file")
        compose.awaitText("Map CSV columns")
        selectColumn("Lift", "Exercise name")
        compose.onNodeWithText("Choose another file").performScrollTo()
        replyCodes.add(400)
        replies.add("""{"detail":"File header was rejected"}""".toResponseBody())

        // When
        compose.onNodeWithText("Preview").performClick()

        // Then
        val error = "The file could not be previewed: File header was rejected"
        compose.awaitText(error)
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onNodeWithContentDescription("Reprise column for Lift").assertTextEquals("Exercise name")
        compose.onNodeWithText("Preview").assertIsEnabled()
        assertEquals(2, requests.size)
    }

    @Test
    fun should_disableFileActions_when_offline() {
        // Given / When
        online.value = false
        showExport()

        // Then
        compose.awaitText("Exporting and importing need a connection")
        compose.onNodeWithText("Download history").assertIsNotEnabled()
        compose.onNodeWithText("Download CSV template").assertIsNotEnabled()
        compose.onNodeWithText("Download JSON template").assertIsNotEnabled()
        compose.onNodeWithText("Choose a history file").assertIsNotEnabled()
    }

    private class Picker : ActivityResultRegistryOwner {
        var answer: Uri? = null
        lateinit var intent: Intent
        override val activityResultRegistry =
            object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    intent = contract.createIntent(org.robolectric.RuntimeEnvironment.getApplication(), input)
                    val result = answer
                    dispatchResult(
                        requestCode,
                        if (result == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                        Intent().setData(result),
                    )
                }
            }
    }

    private class TestDocument(
        private val file: File,
    ) : ContentProvider() {
        override fun onCreate() = true

        override fun getType(uri: Uri) = "text/csv"

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle {
            assertEquals("android:deleteDocument", method)
            assertTrue(file.length() > 0)
            assertTrue(file.delete())
            return Bundle()
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("strong_workouts.csv")) }

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = throw UnsupportedOperationException()

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = throw UnsupportedOperationException()

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = throw UnsupportedOperationException()
    }

    private companion object {
        const val CSV = "exercise,reps\nSquat,5\n"
        const val GENERIC_CSV = "Day,Lift,Kilos,Times\n2026-12-12,Back squat,80,8\n"
        val GENERIC_PREVIEW =
            """
            {"profile":"GENERIC","foreign":true,"rowCount":0,"rows":[],"needsColumnMap":true,"columns":[
              {"header":"Day","samples":["2026-12-12"],"mappedColumn":"performed_on"},
              {"header":"Lift","samples":["Back squat"],"mappedColumn":null},
              {"header":"Kilos","samples":["80"],"mappedColumn":"weight_kg"},
              {"header":"Times","samples":["8"],"mappedColumn":null}]}
            """.trimIndent()
        val MAPPED_PREVIEW =
            GENERIC_PREVIEW
                .replace(
                    "\"rowCount\":0,\"rows\":[],\"needsColumnMap\":true",
                    "\"rowCount\":1,\"rows\":[{\"exerciseName\":\"Back squat\"}]",
                ).replace("\"Back squat\"],\"mappedColumn\":null", "\"Back squat\"],\"mappedColumn\":\"exercise_name\"")
        val PREVIEW =
            """
            {"profile":"STRONG","rowCount":214,"foreign":true,"mappedColumns":["Date","Reps"],"ignoredColumns":["Notes"],
             "problems":[{"line":87,"message":"Reps must be a whole number"}],"rows":[{"exerciseName":"Bench","reps":5}],
             "unresolvedNames":[{"name":"Bench","suggestions":[{"name":"Bench press","exerciseId":"e1","confidence":0.92}]},
                                {"name":"Press"},{"name":"Row"}]}
            """.trimIndent()

        fun brokenBody(): ResponseBody =
            object : ResponseBody() {
                private val stream =
                    object : Source {
                        private var first = true

                        override fun read(
                            sink: Buffer,
                            byteCount: Long,
                        ): Long {
                            if (!first) throw IOException("the connection was lost")
                            first = false
                            sink.write(ByteArray(byteCount.toInt()))
                            return byteCount
                        }

                        override fun timeout() = Timeout.NONE

                        override fun close() = Unit
                    }.buffer()

                override fun contentLength() = -1L

                override fun contentType(): MediaType? = null

                override fun source() = stream
            }
    }
}
