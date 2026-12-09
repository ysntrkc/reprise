package com.reprise.app.symptom

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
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
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.mutation
import com.reprise.app.data.db.toEntity
import com.reprise.app.data.sync.applyChange
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.text
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rUS-w412dp-h915dp")
class DiaryScreenTest {
    private val waitingId = "018f0000-0000-7000-8000-000000000010"
    private val missingId = "018f0000-0000-7000-8000-000000000011"
    private val replacementSession = "018f0000-0000-7000-8000-000000000012"
    private val replacementExercise = "018f0000-0000-7000-8000-000000000013"
    private val openIssueId = "018f0000-0000-7000-8000-000000000001"

    @get:Rule val compose = createComposeRule()
    private val db = inMemoryDb()
    private val model =
        DiaryViewModel(
            SymptomReads(MirrorReads(db.mirror()), db),
            SymptomWrites(db, OutboxRepository(db), syncNow = {}, todayOf = { "2026-11-25" }),
            clock = { Instant.parse("2026-11-25T10:00:00Z") },
            zone = ZoneOffset.UTC,
        )
    private val actions = mutableListOf<String>()

    @After
    fun tearDown() = db.close()

    @Test
    fun should_showAnEmptyDiaryAndUpdateIt_when_aPullLandsWhileOpen() {
        // Given
        show()
        compose.awaitText("No symptoms recorded yet.")
        compose.onNodeWithContentDescription("Back to Stats").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.onNodeWithText("Add symptom", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("Add symptom").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf("add"), actions) }

        // When
        runBlocking {
            applyChange(
                db,
                buildJsonObject {
                    put("entityType", "SYMPTOM_ENTRY")
                    put("id", "018f0000-0000-7000-8000-000000000002")
                    put("version", 1)
                    put("updatedAt", "2026-11-25T09:00:00Z")
                    put("occurredOn", "2026-11-24")
                    put("bodyRegion", "KNEE_LEFT")
                    put("severity", 3)
                },
            )
        }

        // Then
        compose.awaitText("Severity 3/10")
        compose.onNodeWithText("No symptoms recorded yet.").assertDoesNotExist()
    }

    @Test
    fun should_showOpenIssuesAndFoldResolvedIssues_when_bothExist() {
        // Given
        runBlocking {
            db.mirror().upsert(
                listOf(
                    mirrored(
                        "SYMPTOM_ISSUE",
                        openIssueId,
                        """{"title":"Patellar tendon","openedOn":"2026-11-20","bodyRegion":"KNEE_LEFT","version":2}""",
                    ),
                    mirrored(
                        "SYMPTOM_ISSUE",
                        "closed",
                        """{"title":"Ankle","openedOn":"2026-11-17","resolvedOn":"2026-11-19"}""",
                    ),
                ),
            )
        }
        show()
        compose.awaitText("Resolved issues (1)")
        compose.onNodeWithText("Ankle").assertDoesNotExist()

        // When
        compose.onNodeWithText("Resolved issues (1)").assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitText("Ankle")
        compose.onNodeWithText("Close issue").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.awaitText("Resolved issues (2)")
        compose.onNodeWithText("Close issue").assertDoesNotExist()
    }

    @Test
    fun should_showNewestDaysAndRowActions_when_entriesExist() {
        // Given
        seedDiary()
        show()
        compose.awaitText("24 Nov 2026")
        compose.awaitText("21 Nov 2026")

        // When / Then
        val recent =
            compose
                .onNodeWithText("24 Nov 2026")
                .fetchSemanticsNode()
                .boundsInRoot.top
        val older =
            compose
                .onNodeWithText("21 Nov 2026")
                .fetchSemanticsNode()
                .boundsInRoot.top
        assertTrue(recent < older)
        compose.onNode(hasText("Left knee") and hasText("Severity 4/10") and hasText("Patellar tendon")).assertExists()
        compose.onNodeWithText("Sharp on the way down, gone after warm-up.").assertExists()
        compose.onNodeWithText("Deleted issue").assertExists()
        val more = compose.onNodeWithContentDescription("More for Left knee · 24 Nov 2026")
        more.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Left knee · 24 Nov 2026").assertExists()
        compose.onNodeWithText("Edit").performClick()
        more.performClick()
        compose.onNodeWithText("Delete symptom").performClick()
        compose.awaitText("Delete this symptom?")
        compose
            .onNodeWithText(
                "24 Nov 2026 · Left knee · 4/10 · Sharp on the way down, gone after warm-up.",
            ).assertExists()
        compose.onNodeWithText("Keep").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf("edit recent"), actions) }
        more.performClick()
        compose.onNodeWithText("Delete symptom").performClick()
        compose.onNodeWithText("Delete").assertHeightIsAtLeast(48.dp).performClick()
        compose.await { compose.onAllNodesWithText("24 Nov 2026").fetchSemanticsNodes().isEmpty() }
        assertEquals("DELETE", runBlocking { db.outbox().get("SYMPTOM_ENTRY", "recent")?.operation })
    }

    @Test
    fun should_showRangeAndChart_when_aRegionIsChosenAndFilterEntriesByIssue() {
        // Given
        seedDiary()
        show()
        compose.awaitText("Region: All")

        // When
        compose.onNodeWithText("Region: All").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("diary-filter-options").performScrollToNode(hasText("Left knee"))
        compose.onNode(hasText("Left knee") and hasAnyAncestor(hasTestTag("diary-filter-options"))).performClick()

        // Then
        compose.awaitText("Highest severity per day")
        compose.onNodeWithText("Region: Left knee").performClick()
        compose.onNode(hasText("Left knee") and hasAnyAncestor(hasTestTag("diary-filter-options"))).assertIsSelected()
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("3M").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("1Y").assertExists()
        compose.onNodeWithText("All").assertExists()
        compose.onNodeWithText("Custom").assertHeightIsAtLeast(48.dp).performClick()
        compose.awaitText("Custom range")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithContentDescription("Severity for Left knee", substring = true).assertExists()
        compose.onNodeWithText("21 Nov 2026").assertDoesNotExist()
        compose.onNodeWithText("Issue: All").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Other issue").performClick()
        compose.awaitText("No symptoms for this region in this range.")
        compose.onNodeWithText("24 Nov 2026").assertDoesNotExist()
    }

    @Test
    fun should_confirmIssueDeletionAndKeepTheLinkedEntry_when_deleteIsChosen() {
        // Given
        seedWaiting(issueId = openIssueId, targets = true)
        show()
        compose.awaitText("Patellar tendon")

        fun openDelete() {
            compose
                .onNodeWithContentDescription("More for Patellar tendon")
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .performClick()
            compose.onNodeWithText("Delete issue").assertHeightIsAtLeast(48.dp).performClick()
        }

        // When
        openDelete()
        compose.awaitText("Delete this issue?")
        compose.onNodeWithText("Keep").assertHeightIsAtLeast(48.dp).performClick()
        assertNull(runBlocking { db.outbox().get("SYMPTOM_ISSUE", openIssueId) })
        openDelete()
        compose.onNodeWithText("Delete").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.awaitText("Deleted issue")
        assertEquals("DELETE", runBlocking { db.outbox().get("SYMPTOM_ISSUE", openIssueId)?.operation })
        assertEquals(openIssueId, entryLink("issueId"))
    }

    @Test
    fun should_moveTheIssueToOpenAndQueueItsUpdate_when_reopened() {
        // Given
        runBlocking {
            db.mirror().upsert(
                listOf(
                    mirrored(
                        "SYMPTOM_ISSUE",
                        openIssueId,
                        """{"title":"Ankle","openedOn":"2026-11-17","resolvedOn":"2026-11-19","version":2}""",
                    ),
                ),
            )
        }
        show()
        compose.awaitText("Resolved issues (1)")

        // When
        compose.onNodeWithText("Resolved issues (1)").performClick()
        compose.onNodeWithText("Reopen issue").assertHeightIsAtLeast(48.dp).performClick()

        // Then
        compose.awaitText("Close issue")
        compose.onNodeWithText("Resolved issues (1)").assertDoesNotExist()
        val write = runBlocking { db.outbox().get("SYMPTOM_ISSUE", openIssueId) }
        assertEquals(2, write?.baseVersion)
        assertNull(Json.parseToJsonElement(requireNotNull(write?.payload)).jsonObject.text("resolvedOn"))
    }

    @Test
    fun should_showWaitingWithoutRepairButtons_when_everyLinkIsPresentLocally() {
        // Given
        seedWaiting(issueId = openIssueId, targets = true)
        show()

        // When / Then
        compose.awaitText("Waiting for linked record")
        compose.awaitText("The server has not accepted a linked record yet. Edit this entry to remove a link.")
        compose.onNodeWithText("Remove issue link").assertDoesNotExist()
        compose.onNodeWithText("Choose another issue").assertDoesNotExist()
        runBlocking { db.outbox().delete("SYMPTOM_ENTRY", waitingId) }
        compose.await { compose.onAllNodesWithText("Waiting for linked record").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun should_queueTheClearedLink_when_eachBrokenLinkIsRemoved() {
        // Given
        seedWaiting(sessionId = missingId, exerciseId = missingId, issueId = missingId)
        show()
        compose.awaitText("The session this links to was deleted before it reached the server.")

        // When / Then
        for ((link, field) in linkFields) {
            repair("Remove $link link")
            compose.await { entryLink(field) == null }
            assertNull(runBlocking { db.outbox().get("SYMPTOM_ENTRY", waitingId)?.waitingOn })
            parkAgain()
        }
        compose.awaitText("The server has not accepted a linked record yet. Edit this entry to remove a link.")
    }

    @Test
    fun should_queueTheReplacement_when_eachBrokenLinkIsChosenAgain() {
        // Given
        seedWaiting(sessionId = missingId, exerciseId = missingId, issueId = missingId, targets = true)
        show()
        compose.awaitText("The session this links to was deleted before it reached the server.")

        // When / Then
        val choices =
            listOf(
                "25 Nov 2026 · Push A" to replacementSession,
                "Bench press" to replacementExercise,
                "Patellar tendon" to openIssueId,
            )
        for ((linkField, choice) in linkFields.zip(choices)) {
            val (link, field) = linkField
            repair("Choose another $link")
            val (label, id) = choice
            val matches = hasText(label) and hasAnyAncestor(hasTestTag("diary-filter-options"))
            compose.await { compose.onAllNodes(matches).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(matches).assertHeightIsAtLeast(48.dp).performClick()
            compose.await { entryLink(field) == id }
            parkAgain()
        }
        compose.awaitText("The server has not accepted a linked record yet. Edit this entry to remove a link.")
    }

    private val linkFields =
        listOf(
            "session" to "relatedSessionId",
            "exercise" to "relatedExerciseId",
            "issue" to "issueId",
        )

    private fun repair(label: String) {
        compose.awaitText(label)
        compose
            .onNodeWithText(
                label,
            ).performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
    }

    private fun entryLink(field: String): String? =
        runBlocking {
            checkNotNull(db.mirror().get("SYMPTOM_ENTRY", waitingId)).data.let {
                Json.parseToJsonElement(it).jsonObject.text(field)
            }
        }

    private fun parkAgain() {
        runBlocking {
            val queued = checkNotNull(db.outbox().get("SYMPTOM_ENTRY", waitingId))
            assertNull(queued.waitingOn)
            db.outbox().put(queued.copy(waitingOn = "UNRESOLVED_REFERENCE"))
        }
    }

    private fun seedWaiting(
        sessionId: String? = null,
        exerciseId: String? = null,
        issueId: String? = null,
        targets: Boolean = false,
    ) = runBlocking {
        val entry =
            buildJsonObject {
                put("occurredOn", "2026-11-24")
                put("bodyRegion", "KNEE_LEFT")
                put("severity", 4)
                put("version", 2)
                put("relatedSessionId", sessionId)
                put("relatedExerciseId", exerciseId)
                put("issueId", issueId)
            }
        db.mirror().upsert(
            buildList {
                add(mirrored("SYMPTOM_ENTRY", waitingId, entry.toString()))
                if (targets) {
                    add(mirrored("EXERCISE", replacementExercise, """{"name":"Bench press"}"""))
                    add(mirrored("ROUTINE", "routine", """{"name":"Push A"}"""))
                    add(
                        mirrored(
                            "WORKOUT_SESSION",
                            replacementSession,
                            """{"performedOn":"2026-11-25","routineId":"routine"}""",
                        ),
                    )
                    add(
                        mirrored(
                            "SYMPTOM_ISSUE",
                            openIssueId,
                            """{"title":"Patellar tendon","openedOn":"2026-11-20","version":2}""",
                        ),
                    )
                }
            },
        )
        db.outbox().put(
            mutation(waitingId, entityType = "SYMPTOM_ENTRY", waitingOn = "UNRESOLVED_REFERENCE").toEntity(),
        )
    }

    private fun show() =
        compose.setContent {
            DiaryScreen(
                model,
                onBack = {},
                onAdd = { actions += "add" },
                onEdit = { actions += "edit $it" },
            )
        }

    private fun seedDiary() =
        runBlocking {
            db.mirror().upsert(
                listOf(
                    mirrored(
                        "SYMPTOM_ISSUE",
                        "knee",
                        """{"title":"Patellar tendon","openedOn":"2026-11-20","resolvedOn":"2026-11-22"}""",
                    ),
                    mirrored(
                        "SYMPTOM_ISSUE",
                        "other",
                        """{"title":"Other issue","openedOn":"2026-11-20","resolvedOn":"2026-11-23"}""",
                    ),
                    mirrored(
                        "SYMPTOM_ENTRY",
                        "older",
                        """{"occurredOn":"2026-11-21","bodyRegion":"LOWER_BACK","severity":2,"issueId":"missing"}""",
                    ),
                    mirrored(
                        "SYMPTOM_ENTRY",
                        "recent",
                        """{"occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":4,"issueId":"knee","description":"Sharp on the way down, gone after warm-up."}""",
                    ),
                ),
            )
        }

    private fun mirrored(
        type: String,
        id: String,
        data: String,
    ) = MirrorEntity(type, id, "2026-11-24T10:00:00Z", null, data)
}
