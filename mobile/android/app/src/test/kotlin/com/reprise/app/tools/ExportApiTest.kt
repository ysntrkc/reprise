package com.reprise.app.tools

import com.reprise.core.api.model.ImportConfirmRequest
import com.reprise.core.api.model.NameDecision
import com.reprise.core.api.model.SessionExportRow
import com.reprise.core.tools.ExportOptions
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.TimeZone

class ExportApiTest : ToolApiFixture() {
    private val api = ExportApi(client, online)
    private val options = ExportOptions("sessions", "CSV", "FULL", "2026-11-01", "2026-11-25")
    private val draft =
        ImportConfirmRequest(
            rows = listOf(SessionExportRow(exerciseName = "Squat", reps = 5)),
            decisions = listOf(NameDecision("Squat", NameDecision.Action.LINK, "e/1")),
        )

    @Test
    fun should_streamTheExportAndTemplatesAndArchive_when_downloaded() =
        runTest {
            // Given
            reply(CSV)
            reply("csv template")
            reply("json template")
            reply("archive bytes")

            // When
            val export = ByteArrayOutputStream().also { api.export(options, it) }
            val csv = ByteArrayOutputStream().also { api.downloadTemplate("CSV", it) }
            val json = ByteArrayOutputStream().also { api.downloadTemplate("JSON", it) }
            val archive = ByteArrayOutputStream().also { api.downloadArchive(it) }

            // Then
            assertArrayEquals(CSV.toByteArray(), export.toByteArray())
            assertArrayEquals("csv template".toByteArray(), csv.toByteArray())
            assertArrayEquals("json template".toByteArray(), json.toByteArray())
            assertArrayEquals("archive bytes".toByteArray(), archive.toByteArray())
            val paths =
                listOf(
                    "/export/sessions?format=CSV&profile=FULL&from=2026-11-01&to=2026-11-25",
                    "/export/sessions/template?format=csv",
                    "/export/sessions/template?format=json",
                    "/export/archive",
                )
            for (path in paths) assertEquals(0L, request("GET", path).bodySize)
        }

    @Test
    fun should_sendTheFileAndDeviceTimeZone_when_previewingImport() =
        runTest {
            // Given
            reply("""{"rowCount":1,"rows":[{"exerciseName":"Squat","reps":5}]}""")

            // When
            val previousZone = TimeZone.getDefault()
            val result =
                try {
                    TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
                    api.previewImport("sessions.csv", "text/csv") { CSV.byteInputStream() }
                } finally {
                    TimeZone.setDefault(previousZone)
                }

            // Then
            assertEquals(1, result.rowCount)
            assertEquals(draft.rows, result.rows)
            val sent = request("POST", "/import/sessions")
            val contentType = checkNotNull(sent.headers["Content-Type"])
            assertTrue(contentType.startsWith("multipart/form-data; boundary="))
            val boundary = contentType.substringAfter("boundary=")
            val expected =
                "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"sessions.csv\"\r\n" +
                    "Content-Type: text/csv\r\n\r\n" +
                    "$CSV\r\n" +
                    "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"timeZone\"\r\n\r\n" +
                    "Pacific/Auckland\r\n" +
                    "--$boundary--\r\n"
            assertArrayEquals(expected.toByteArray(), checkNotNull(sent.body).toByteArray())
        }

    @Test
    fun should_sendAJsonMultipartPart_when_previewingWithAColumnMap() =
        runTest {
            // Given
            reply("""{"profile":"GENERIC","rowCount":1,"rows":[{"exerciseName":"Squat","reps":5}]}""")
            val csv = "Training Day,Lift,Times,Private Note\n2026-12-12,Squat,5,example\n"
            val map =
                mapOf(
                    "Training Day" to "performed_on",
                    "Lift" to "exercise_name",
                    "Times" to "reps",
                    "Private Note" to "ignore",
                )

            // When
            val preview = api.previewImport("training.csv", "text/csv", columnMap = map) { csv.byteInputStream() }

            // Then
            assertEquals(draft.rows, preview.rows)
            val sent = request("POST", "/import/sessions")
            val boundary = checkNotNull(sent.headers["Content-Type"]).substringAfter("boundary=")
            val parts = checkNotNull(sent.body).utf8().split("--$boundary")
            assertTrue(parts.single { it.contains("name=\"file\"") }.contains(csv))
            assertTrue(parts.any { it.contains("name=\"timeZone\"") })
            val columnMap = parts.single { it.contains("name=\"columnMap\"") }
            assertTrue(columnMap.contains("Content-Type: application/json\r\n"))
            assertEquals(
                """{"Training Day":"performed_on","Lift":"exercise_name","Times":"reps","Private Note":"ignore"}""",
                columnMap.substringAfter("\r\n\r\n").trimEnd('\r', '\n'),
            )
        }

    @Test
    fun should_sendTheRowsAndDecisionsAsJson_when_confirmingImport() =
        runTest {
            // Given
            reply("""{"created":1,"updated":0,"skipped":0}""")

            // When
            val result = api.confirmImport(draft)

            // Then
            assertEquals(1, result.created)
            assertJson(
                "POST",
                "/import/sessions/confirm",
                """{"rows":[{"exerciseName":"Squat","reps":5}],"decisions":[{"name":"Squat","action":"LINK","exerciseId":"e/1"}]}""",
            )
        }

    @Test
    fun should_surfaceTheProblem_when_theFileCannotBeImported() =
        runTest {
            // Given
            reply("""{"detail":"Unrecognised session file"}""", 422)

            // When / Then
            assertProblem(422, "Unrecognised session file") {
                api.previewImport("sessions.csv", "text/csv") { CSV.byteInputStream() }
            }
        }

    @Test
    fun should_sendNoRequests_when_offline() =
        runTest {
            // Given
            online.value = false
            val sink = ByteArrayOutputStream()
            val message = "Exporting and importing need a connection"

            // When / Then
            assertOffline(message) { api.export(options, sink) }
            assertOffline(message) { api.downloadTemplate("CSV", sink) }
            assertOffline(message) { api.downloadArchive(sink) }
            assertOffline(message) { api.previewImport("sessions.csv", "text/csv") { error("file opened offline") } }
            assertOffline(message) { api.confirmImport(draft) }
            assertEquals(0, sink.size())
        }

    private companion object {
        const val CSV = "exercise,reps\nSquat,5\n"
    }
}
