package com.reprise.app.session.screen

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.symptom.SymptomEditorViewModel
import com.reprise.app.symptom.SymptomReads
import com.reprise.app.symptom.SymptomWrites
import com.reprise.core.text
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h915dp")
class SessionSymptomTest {
    @get:Rule val compose = createComposeRule()

    private val catalogueId = uuid(200)
    private val catalogue = exercise(1, 0, listOf(set(10)), exerciseId = catalogueId)
    private val customName = "Floor press ".repeat(12).trim()
    private val custom = exercise(2, 1, listOf(set(20)), customName = customName)
    private val draft = session(catalogue, custom, routineId = uuid(800))
    private val rig = SessionRig(draft)

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_saveASessionLinkedEntryAndStayInList_when_recordedFromTheFooter() {
        // Given
        show()
        rig.viewModel.showList()
        compose.awaitText("Add exercise")

        // When
        compose
            .onNodeWithText("Record symptom for this session")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertPrefill()
        assertField("Exercise", "None")
        save()

        // Then
        compose.awaitText("Add exercise")
        val payload = savedPayload()
        assertEquals(rig.id, payload.text("relatedSessionId"))
        assertEquals(draft.performedOn, payload.text("occurredOn"))
        assertNull(payload.text("relatedExerciseId"))
        assertEquals(SessionView.LIST, rig.viewModel.view)
        assertEquals(draft, rig.stored())
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_saveAnExerciseLinkedEntryAndReturnToFocus_when_recordedFromExerciseDetail() {
        // Given
        show()
        compose.awaitText("Bench press")
        compose.onNodeWithText("Bench press").performClick()

        // When
        compose.onNodeWithText("Record a symptom for Bench press").assertHeightIsAtLeast(48.dp).performClick()
        assertPrefill()
        assertField("Exercise", "Bench press")
        save()

        // Then
        compose.awaitText("Bench press")
        val payload = savedPayload()
        assertEquals(rig.id, payload.text("relatedSessionId"))
        assertEquals(catalogueId, payload.text("relatedExerciseId"))
        assertNull(payload.text("customExerciseName"))
        assertEquals(SessionView.FOCUS, rig.viewModel.view)
        assertEquals(draft, rig.stored())
        assertEquals(0, rig.updates)
    }

    @Test
    fun should_snapshotACustomExerciseName_when_recordedFromExerciseDetail() {
        // Given
        show()
        rig.viewModel.focus(custom.id)
        compose.awaitText(customName)
        compose.onNodeWithText(customName).performClick()

        // When
        compose.onNodeWithText("Record a symptom for $customName").assertHeightIsAtLeast(48.dp).performClick()
        assertPrefill()
        val snapshot = customName.take(120)
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasText(snapshot))
        compose.onNodeWithText(snapshot).assertExists()
        save()

        // Then
        val payload = savedPayload()
        assertEquals(rig.id, payload.text("relatedSessionId"))
        assertEquals(snapshot, payload.text("customExerciseName"))
        assertNull(payload.text("relatedExerciseId"))
    }

    @Test
    fun should_updateTheFocusNote_when_aSymptomArrivesAndItsIssueIsResolved() {
        // Given
        show()
        compose.awaitText("Bench press")
        val note = "Left knee · severity 4 · 3 days ago · Patellar tendon"
        compose.onNodeWithText(note).assertDoesNotExist()

        // When
        runBlocking {
            rig.db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "SYMPTOM_ENTRY",
                        "knee",
                        "2026-11-11T10:00:00Z",
                        null,
                        """{"occurredOn":"2026-11-11","bodyRegion":"KNEE_LEFT","severity":4,"relatedExerciseId":"$catalogueId","issueId":"tendon"}""",
                    ),
                    issue("""{"title":"Patellar tendon"}"""),
                ),
            )
        }

        // Then
        compose.awaitText(note)
        compose.onNodeWithText("⚠ $note").assertDoesNotExist()
        runBlocking {
            rig.db.mirror().upsert(
                listOf(issue("""{"title":"Patellar tendon","resolvedOn":"2026-11-14"}""")),
            )
        }
        compose.await { compose.onAllNodesWithText(note).fetchSemanticsNodes().isEmpty() }
    }

    private fun show() {
        rig.routine(uuid(800), """{"name":"Push A","exercises":[]}""")
        rig.exercise(catalogueId, "Bench press", "barbell")
        val reads = SymptomReads(MirrorReads(rig.db.mirror()), rig.db)
        val writes = SymptomWrites(rig.db, OutboxRepository(rig.db), syncNow = {}, todayOf = { draft.performedOn })
        compose.setContent {
            SessionScreen(
                rig.viewModel,
                onBack = {},
                symptomReads = reads,
                newSymptomEditor = { SymptomEditorViewModel(null, reads, writes, clock = { rig.now }, prefill = it) },
            )
        }
        compose.await {
            rig.viewModel.model.value
                ?.focus != null
        }
    }

    private fun assertPrefill() {
        compose.awaitText("Record symptom")
        compose.onNodeWithContentDescription("Close").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        assertField("Date", "14 Nov 2026")
        assertField("Session", "14 Nov 2026 · Push A")
    }

    private fun assertField(
        label: String,
        value: String,
    ) {
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasContentDescription(label))
        compose.await { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription(label) and hasText(value)).assertExists()
    }

    private fun save() {
        compose.onNodeWithTag("symptom-fields").performScrollToNode(hasContentDescription("Body region"))
        compose.onNodeWithContentDescription("Body region").performClick()
        val option = hasText("Left knee") and hasAnyAncestor(hasTestTag("diary-filter-options"))
        compose.onNodeWithTag("diary-filter-options").performScrollToNode(option)
        compose.onNode(option).performClick()
        compose.onNodeWithText("Save symptom").assertHeightIsAtLeast(48.dp).performClick()
        compose.await { compose.onAllNodesWithText("Record symptom").fetchSemanticsNodes().isEmpty() }
    }

    private fun savedPayload() =
        runBlocking {
            val queued =
                rig.db
                    .outbox()
                    .allOrdered()
                    .single()
            assertEquals("SYMPTOM_ENTRY", queued.entityType)
            Json.parseToJsonElement(requireNotNull(queued.payload)).jsonObject
        }

    private fun issue(data: String) = MirrorEntity("SYMPTOM_ISSUE", "tendon", "2026-11-14T12:00:00Z", null, data)
}
