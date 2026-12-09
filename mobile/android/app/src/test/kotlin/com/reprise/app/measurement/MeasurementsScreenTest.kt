package com.reprise.app.measurement

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.stats.StatsCache
import com.reprise.core.units.WeightUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h915dp")
class MeasurementsScreenTest {
    @get:Rule val compose = createComposeRule()
    private val online = MutableStateFlow(true)
    private val cache = StatsCache { NOW }
    private val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile private var firstPage = page(row())

    @Volatile private var weightSeries: String? = null
    private var displayUnit by mutableStateOf(WeightUnit.KG)

    @Volatile private var readStatus = 200

    @Volatile private var postStatus = 201

    @Volatile private var putStatus = 200

    @Volatile private var deleteStatus = 204
    private val server = MockWebServer()

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun should_appendOlderRows_when_loadingTheNextCursor() {
        // Given
        firstPage = page(row(), cursor = "older+/")
        show()
        compose.awaitText("After training")

        // When
        click("Load older measurements")

        // Then
        compose.awaitText("14 Nov 2026")
        compose.onNodeWithText("After training").assertExists()
        compose.onNodeWithText("Load older measurements").assertDoesNotExist()
        assertTrue(requests.any { it.requestUrl?.queryParameter("cursor") == "older+/" })
    }

    @Test
    fun should_switchFieldAndUseTheConfiguredUnit_when_showingTheTrendAndList() {
        // Given
        show(WeightUnit.LB)
        compose.awaitText("179.5 lb")
        compose.awaitText("Weight 179.5 lb · Waist 84.5 cm")

        // When
        click("Waist")

        // Then
        compose.awaitText("84.5 cm")
        compose.onNodeWithText("Waist").assertIsSelected()
        assertEquals(listOf("weightKg", "waistCm"), requests.mapNotNull { it.requestUrl?.queryParameter("field") })
    }

    @Test
    fun should_keepReadableTrend_when_aServerPointHasAnUnsupportedYear() {
        // Given
        weightSeries = weights("0050-01-15" to 84, "2026-11-14" to 90, DAY to 81)

        // When
        show()

        // Then
        compose.awaitText("1 measurement point could not be read.")
        compose.onNodeWithContentDescription("Weight over 2 measurements, from 90 kg to 81 kg").assertExists()
    }

    @Test
    fun should_keepTheSelectedDay_when_anOlderPointIsLoaded() {
        // Given
        val points =
            arrayOf(
                "2026-11-16" to 85,
                "2026-11-17" to 84,
                "2026-11-18" to 83,
                "2026-11-19" to 82,
                DAY to 81,
            )
        weightSeries = weights(*points)
        show()
        val chart = compose.onNodeWithContentDescription("Weight over 5 measurements, from 85 kg to 81 kg")
        compose.await { chart.isDisplayed() }
        repeat(2) {
            val previous =
                chart
                    .fetchSemanticsNode()
                    .config[SemanticsActions.CustomActions]
                    .single { it.label == "Previous point" }
            compose.runOnIdle { assertTrue(previous.action()) }
            compose.waitForIdle()
        }
        compose.awaitText("Weight · 18 Nov 2026")

        // When
        weightSeries = weights("2026-11-15" to 86, *points)
        online.value = false
        compose.awaitText("Offline · as of 14:02")
        online.value = true

        // Then
        val reloaded = compose.onNodeWithContentDescription("Weight over 6 measurements, from 86 kg to 81 kg")
        compose.await { reloaded.isDisplayed() }
        compose.onNodeWithText("Weight · 18 Nov 2026").assertExists()
    }

    @Test
    fun should_showOnePointAndEmptyCopy_when_noListRowsExist() {
        // Given / When
        firstPage = page()
        show()

        // Then
        compose.awaitText("No measurements yet. Add your first.")
        compose.awaitText("Add another value to see a trend.")
    }

    @Test
    fun should_restoreTheListAndTrend_when_retrySucceedsAfterAReadFailure() {
        // Given
        readStatus = 503
        show()
        compose.awaitText("Couldn't reach Reprise.")

        // When
        readStatus = 200
        click("Retry")

        // Then
        compose.awaitText("After training")
        compose.awaitText("81.42 kg")
        compose.onNodeWithText("Couldn't reach Reprise.").assertDoesNotExist()
    }

    @Test
    fun should_keepHeldAnswers_when_offlineOrRefreshFails() {
        // Given
        show()
        compose.awaitText("After training")
        compose.awaitText("81.42 kg")

        // When / Then
        online.value = false
        compose.awaitText("Offline · as of 14:02")
        compose.onNodeWithText("After training").assertExists()
        readStatus = 503
        online.value = true
        compose.awaitText("Couldn't refresh · as of 14:02")
        compose.onNodeWithText("After training").assertExists()
        compose.onNodeWithText("Retry").assertExists()
    }

    @Test
    fun should_postCanonicalWeightAndUuidV7_when_addingAMeasurement() {
        // Given
        firstPage = page()
        show()
        click("Add")
        compose.awaitText("21 Nov 2026")
        field("Weight (kg)").performTextReplacement("81.42")

        // When
        click("Save measurement")

        // Then
        compose.awaitText("Saved note")
        val post = write("POST")
        val body = body(post)
        assertEquals(7, UUID.fromString(body.getValue("id").jsonPrimitive.content).version())
        assertEquals(81.42, body.getValue("weightKg").jsonPrimitive.double, 0.0)
        assertEquals(DAY, body.getValue("measuredOn").jsonPrimitive.content)
        assertEquals(null, post.getHeader("If-Match"))
    }

    @Test
    fun should_keepTypedKg_when_theDisplayUnitChangesBeforeSaving() {
        // Given
        show()
        click("Add")
        field("Weight (kg)").performTextReplacement("70")

        // When
        compose.runOnIdle { displayUnit = WeightUnit.LB }
        val pounds = field("Weight (lb)").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
        click("Save measurement")

        // Then
        compose.awaitText("Saved note")
        assertEquals(70.0, body(write("POST")).getValue("weightKg").jsonPrimitive.double, 0.0)
        assertEquals("154.3", pounds)
    }

    @Test
    fun should_disableDatesBelowThePickerYearFloor_when_choosingTheMeasurementDate() {
        // Given
        show()
        click("Add")
        click("Date")
        compose.awaitText("OK")
        compose.onNodeWithContentDescription("Switch to text input mode").performClick()

        // When
        field("Date").performTextReplacement("01151899")

        // Then
        compose.onNodeWithText("OK").assertIsNotEnabled()
    }

    @Test
    fun should_defaultToTheDeviceDayAndDisableFutureDates_when_choosingTheMeasurementDate() {
        // Given: this instant is tomorrow in the device zone.
        firstPage = page()
        show(zone = ZoneId.of("Pacific/Kiritimati"))
        click("Add")
        compose.awaitText("22 Nov 2026")

        // When
        click("Date")
        compose.awaitText("OK")
        compose.onNodeWithContentDescription("Switch to text input mode").performClick()
        field("Date").performTextReplacement("11232026")
        compose.onNodeWithText("OK").assertIsNotEnabled()
        field("Date").performTextReplacement("11202026")
        click("OK")
        compose.awaitText("20 Nov 2026")
        field("Weight (kg)").performTextReplacement("82")
        click("Save measurement")

        // Then
        compose.awaitText("Saved note")
        assertEquals("2026-11-20", body(write("POST")).getValue("measuredOn").jsonPrimitive.content)
    }

    @Test
    fun should_waitForASecondSaveAndKeepUntypedValues_when_theChosenDayAlreadyExists() {
        // Given
        postStatus = 409
        show()
        click("Add")
        field("Waist (cm)").performTextReplacement("86")

        // When
        click("Save measurement")

        // Then
        compose.awaitText("A measurement already existed for this date. You are editing it now.")
        assertFalse(requests.any { it.method == "PUT" })
        assertTrue(
            requests.any {
                it.requestUrl?.queryParameter("from") == DAY &&
                    it.requestUrl?.queryParameter("to") == DAY
            },
        )
        click("Save measurement")
        compose.awaitText("Saved note")
        val put = write("PUT")
        assertEquals("7", put.getHeader("If-Match"))
        val body = body(put)
        assertEquals(81.42, body.getValue("weightKg").jsonPrimitive.double, 0.0)
        assertEquals(86.0, body.getValue("waistCm").jsonPrimitive.double, 0.0)
        assertEquals("After training", body.getValue("note").jsonPrimitive.content)
    }

    @Test
    fun should_keepExactKgAndUseTheFormVersion_when_anUntouchedPoundReadoutIsSaved() {
        // Given
        show(WeightUnit.LB)
        openEdit()
        field("Weight (lb)").assert(hasText("179.5"))
        field("Note").performScrollTo().performTextReplacement("Edited note")

        // When
        click("Save measurement")

        // Then
        compose.awaitText("Saved note")
        val put = write("PUT")
        assertEquals("$ROUTE/m1", put.requestUrl?.encodedPath)
        assertEquals("7", put.getHeader("If-Match"))
        val body = body(put)
        assertEquals(81.42, body.getValue("weightKg").jsonPrimitive.double, 0.0)
        assertEquals(84.5, body.getValue("waistCm").jsonPrimitive.double, 0.0)
    }

    @Test
    fun should_keepAnExistingFourDigitDate_when_editing() {
        // Given
        firstPage = page(row(date = "0001-01-01"))
        show()
        openEdit()

        // When: opening the picker for a legacy date must still allow cancelling.
        click("Date")
        compose.awaitText("OK")
        compose.onNode(hasText("Cancel") and hasAnySibling(hasText("OK"))).performClick()
        click("Save measurement")

        // Then
        compose.awaitText("Saved note")
        val put = write("PUT")
        assertEquals("0001-01-01", body(put).getValue("measuredOn").jsonPrimitive.content)
        assertEquals("7", put.getHeader("If-Match"))
    }

    @Test
    fun should_loadServerValuesAndVersion_when_anEditConflicts() {
        // Given
        putStatus = 409
        show()
        openEdit()
        field("Weight (kg)").performTextReplacement("82")

        // When
        click("Save measurement")

        // Then
        compose.awaitText("This measurement changed elsewhere. The server values are shown.")
        field("Weight (kg)").assert(hasText("83"))
        assertEquals("7", write("PUT").getHeader("If-Match"))
        putStatus = 200
        click("Save measurement")
        compose.awaitText("Saved note")
        assertEquals(listOf("7", "8"), requests.filter { it.method == "PUT" }.map { it.getHeader("If-Match") })
    }

    @Test
    fun should_deleteWithTheFormVersionAndRefresh_when_confirmed() {
        // Given
        show()
        openEdit()

        // When
        click("Delete measurement")
        compose.awaitText("Delete this measurement?")
        compose.onNodeWithText("21 Nov 2026 · Weight 81.42 kg · Waist 84.5 cm").assertExists()

        // Then
        assertFalse(requests.any { it.method == "DELETE" })
        click("Delete")
        compose.awaitText("No measurements yet. Add your first.")
        assertEquals("7", write("DELETE").getHeader("If-Match"))
    }

    @Test
    fun should_showTheServerDetail_when_deleteIsRefused() {
        // Given
        deleteStatus = 422
        show()
        openEdit()
        click("Delete measurement")

        // When
        click("Delete")

        // Then
        compose.awaitText("The server refused this measurement change.")
        compose.onNodeWithText("Keep").assertExists()
    }

    @Test
    fun should_disableSaveAndDiscardOnCancel_when_offline() {
        // Given
        online.value = false
        show()
        compose.awaitText("Measurements need a connection.")

        // When
        click("Add")
        field("Weight (kg)").performTextReplacement("82")

        // Then
        compose.awaitText("Measurement changes need a connection")
        compose.onNodeWithText("Save measurement").assertIsNotEnabled()
        click("Cancel")
        compose.awaitText("Body measurements")
        compose.onNodeWithText("Save measurement").assertDoesNotExist()
        assertTrue(requests.isEmpty())
    }

    @Test
    fun should_announceDraftValidationAndSendNothing_when_valuesAreMissingOrOutOfRange() {
        // Given
        show()
        click("Add")

        // When / Then
        click("Save measurement")
        compose.awaitText("Enter at least one measured value")
        compose.onNodeWithText("Enter at least one measured value").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        field("Weight (kg)").performTextReplacement("5")
        click("Save measurement")
        compose.awaitText("Weight must be at least 20 kg")
        assertFalse(requests.any { it.method == "POST" })
    }

    private fun openEdit() {
        compose.awaitText("After training")
        click("After training")
        compose.awaitText("Edit measurement")
    }

    private fun show(
        unit: WeightUnit = WeightUnit.KG,
        zone: ZoneId = ZoneId.of("UTC"),
    ) {
        displayUnit = unit
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += request
                    return answer(request)
                }
            }
        val api = MeasurementApi(ApiClient(server.url("/api/v1").toString(), MemoryTokenStore()), online, cache)
        val model = MeasurementsViewModel(api, cache, online)
        compose.setContent {
            LaunchedEffect(model) { model.observe() }
            MeasurementsScreen(model, displayUnit, zone, { NOW }, onBack = {})
        }
    }

    private fun answer(request: RecordedRequest): MockResponse =
        when (request.method) {
            "POST" -> {
                save(postStatus, "duplicate-resource")
            }

            "PUT" -> {
                save(putStatus, "version-conflict")
            }

            "DELETE" -> {
                if (deleteStatus == 204) {
                    firstPage = page()
                    reply(204, "")
                } else {
                    problem(deleteStatus, "refused")
                }
            }

            else -> {
                read(request)
            }
        }

    private fun read(request: RecordedRequest): MockResponse {
        val url = checkNotNull(request.requestUrl)
        val result =
            when {
                url.encodedPath == "$ROUTE/m1" -> {
                    row(weight = 83.0, version = 8)
                }

                url.queryParameter("field") == "waistCm" -> {
                    series("waistCm", "cm", 84.5)
                }

                url.queryParameter("field") == "weightKg" -> {
                    weightSeries ?: if (firstPage == page()) {
                        """{"field":"weightKg","unit":"kg","points":[{"date":"$DAY","value":81.42}]}"""
                    } else {
                        series("weightKg", "kg", 81.42)
                    }
                }

                url.queryParameter("from") == DAY -> {
                    page(row())
                }

                url.queryParameter("cursor") == "older+/" -> {
                    page(row(id = "m2", date = "2026-11-14", note = "Older note"))
                }

                else -> {
                    firstPage
                }
            }
        return if (readStatus == 200) reply(200, result) else reply(readStatus, "")
    }

    private fun save(
        status: Int,
        type: String,
    ): MockResponse {
        if (status == 409) return problem(status, type)
        val saved = row(version = 8, note = "Saved note")
        firstPage = page(saved)
        return reply(status, saved)
    }

    private fun problem(
        status: Int,
        type: String,
    ) = reply(
        status,
        """{"type":"https://reprise.test/problems/$type","detail":"The server refused this measurement change."}""",
    )

    private fun click(text: String) {
        val node = compose.onNodeWithText(text)
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun field(label: String) = compose.onNode(hasText(label) and hasSetTextAction())

    private fun write(method: String) = requests.single { it.method == method }

    private fun body(request: RecordedRequest) = Json.parseToJsonElement(request.body.clone().readUtf8()).jsonObject

    private companion object {
        const val DAY = "2026-11-21"
        const val ROUTE = "/api/v1/body-measurements"
        val NOW = Instant.parse("2026-11-21T14:02:00Z")

        fun row(
            id: String = "m1",
            date: String = DAY,
            weight: Double = 81.42,
            version: Int = 7,
            note: String = "After training",
        ) = """{"id":"$id","measuredOn":"$date","weightKg":$weight,"waistCm":84.5,"note":"$note","version":$version}"""

        fun page(
            items: String = "",
            cursor: String? = null,
        ) = """{"items":[$items],"hasMore":${cursor != null},"nextCursor":${cursor?.let { "\"$it\"" }}}"""

        fun series(
            field: String,
            unit: String,
            value: Double,
        ) =
            """{"field":"$field","unit":"$unit","points":[{"date":"2026-11-14","value":90},{"date":"$DAY","value":$value}]}"""

        fun weights(vararg points: Pair<String, Int>): String {
            val entries = points.joinToString(",") { (date, value) -> """{"date":"$date","value":$value}""" }
            return """{"field":"weightKg","unit":"kg","points":[$entries]}"""
        }

        fun reply(
            status: Int,
            body: String,
        ) = MockResponse().setResponseCode(status).setBody(body)
    }
}
