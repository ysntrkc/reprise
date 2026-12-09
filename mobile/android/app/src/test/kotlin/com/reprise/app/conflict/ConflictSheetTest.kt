package com.reprise.app.conflict

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.auth.awaitText
import com.reprise.app.data.db.ConflictEntity
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.toEntity
import com.reprise.core.sync.OutboxMutation
import com.reprise.core.sync.SyncOperation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneOffset
import java.util.Locale
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class ConflictSheetTest {
    @get:Rule val compose = createComposeRule()
    private val db = inMemoryDb()
    private val viewModel =
        ConflictViewModel(
            db = db,
            clock = { Instant.parse("2026-11-11T20:00:00Z") },
            zone = ZoneOffset.UTC,
            locale = Locale.UK,
        )

    @After
    fun tearDown() = db.close()

    private fun conflict(
        id: String = "s1",
        type: String = "WORKOUT_SESSION",
        reason: String = "VERSION_MISMATCH",
        operation: String = "UPSERT",
        serverVersion: Int? = 4,
        server: String? =
            """{"routineId":"r1","performedOn":"2026-11-11","updatedAt":"2026-11-11T19:05:00Z",""" +
                """"exercises":[{"sets":[{},{}]}]}""",
        local: String? =
            """{"routineId":"r1","performedOn":"2026-11-11","clientUpdatedAt":"2026-11-11T18:42:00Z",""" +
                """"exercises":[{"sets":[{},{},{}]}]}""",
        raisedAt: String = "2026-11-11T19:10:00Z",
    ) = runBlocking {
        db.conflicts().put(ConflictEntity(type, id, reason, operation, serverVersion, server, local, raisedAt))
    }

    private fun show() {
        runBlocking { db.mirror().upsert(listOf(MirrorEntity("ROUTINE", "r1", "t", null, """{"name":"Push day"}"""))) }
        compose.setContent { ConflictSheet(viewModel) }
    }

    @Test
    fun should_showBothCopiesWithTheFrameCopy_when_aConflictWaits() {
        // Given
        conflict()
        conflict(id = "s2", raisedAt = "2026-11-11T19:20:00Z")

        // When
        show()

        // Then
        compose.awaitText("1 OF 2 TO SETTLE")
        compose.onNodeWithText("This session changed in two places.").assertExists()
        compose
            .onNodeWithText(
                "Push day, Wednesday 11 November. Pick the copy to keep; the other is discarded.",
            ).assertExists()
        compose.onNodeWithText("Yours").assertExists()
        compose.onNodeWithText("edited 18:42").assertExists()
        compose.onNodeWithText("On the server").assertExists()
        compose.onNodeWithText("edited 19:05").assertExists()
        compose.onNodeWithText("1 · 3").assertExists()
        compose.onNodeWithText("1 · 2").assertExists()
        compose.onNodeWithText("Keep mine").assertExists()
        compose.onNodeWithText("Keep theirs").assertExists()
    }

    @Test
    fun should_settleItAndShowTheNext_when_keepTheirsIsTapped() {
        // Given
        conflict()
        conflict(
            id = "s2",
            type = "ROUTINE",
            server = """{"name":"Legs"}""",
            local = """{"name":"Legs, heavy"}""",
            raisedAt = "2026-11-11T19:20:00Z",
        )
        show()
        compose.awaitText("1 OF 2 TO SETTLE")

        // When
        compose.onNodeWithText("Keep theirs").performClick()

        // Then: one at a time, oldest first
        compose.awaitText("This routine changed in two places.")
        compose.onNodeWithText("1 OF 1 TO SETTLE").assertExists()
        assertEquals(1, runBlocking { db.conflicts().count() })
        val mirrored = Json.parseToJsonElement(runBlocking { db.mirror().get("WORKOUT_SESSION", "s1") }!!.data)
        assertEquals("4", mirrored.jsonObject["version"].toString())
    }

    @Test
    fun should_close_when_theLastConflictIsSettled() {
        // Given
        conflict()
        show()
        compose.awaitText("1 OF 1 TO SETTLE")

        // When
        compose.onNodeWithText("Keep mine").performClick()

        // Then: queued again at the server's version
        compose.await { compose.onAllNodes(hasText("1 OF 1 TO SETTLE")).fetchSemanticsNodes().isEmpty() }
        assertEquals(4, runBlocking { db.outbox().get("WORKOUT_SESSION", "s1") }!!.baseVersion)
    }

    @Test
    fun should_offerOnlyKeepForReview_when_theServerNamedNoVersion() {
        // Given
        conflict(serverVersion = null, server = null)
        show()

        // When
        compose.awaitText(
            "The server's answer was incomplete, so this change has been kept for review rather than applied.",
        )
        compose.onNodeWithText("Keep theirs").assertDoesNotExist()
        compose.onNodeWithText("Keep for review").performClick()

        // Then
        compose.await { runBlocking { db.deadLetters().all() }.size == 1 }
        assertEquals(0, runBlocking { db.conflicts().count() })
    }

    @Test
    fun should_sayItCouldNotSave_when_theChoiceFails() {
        // Given: a refused reopen whose server copy has no completion time cannot be kept left completed
        conflict(reason = "REOPEN_WINDOW_CLOSED", server = """{"status":"COMPLETED","completedAt":null}""")
        show()
        compose.awaitText("Keep my changes, left completed")

        // When
        compose.onNodeWithText("Keep my changes, left completed").performClick()

        // Then: never silent; the conflict stays to be tried again
        compose.awaitText("Could not save your choice. Try again.")
        assertEquals(1, runBlocking { db.conflicts().count() })
    }

    @Test
    fun should_showTheQueuedEditAndItsIntent_when_aNewerDeleteIsQueued() {
        // Given: after the refusal the user deleted the routine
        conflict(id = "r9", type = "ROUTINE", server = """{"name":"Legs"}""", local = """{"name":"Legs, heavy"}""")
        runBlocking {
            db.outbox().put(
                OutboxMutation(
                    entityType = "ROUTINE",
                    entityId = "r9",
                    operation = SyncOperation.DELETE,
                    baseVersion = 2,
                    clientUpdatedAt = "2026-11-11T19:30:00Z",
                    queuedAt = "2026-11-11T19:30:00Z",
                ).toEntity(),
            )
        }

        // When
        show()

        // Then
        compose.awaitText("You deleted this routine, and it changed on the server since.")
        compose.onNodeWithText("Yours").assertDoesNotExist()

        // When
        compose.onNodeWithText("Delete it anyway").performClick()

        // Then: the delete stays queued at the server's version
        compose.await { runBlocking { db.conflicts().count() } == 0 }
        assertEquals(4, runBlocking { db.outbox().get("ROUTINE", "r9") }!!.baseVersion)
    }

    @Test
    fun should_showTheFirstDifferingSet_when_twoSessionCopiesDisagree() = differingSet(pounds = false)

    @Test
    fun should_showTheSetInPounds_when_theAccountUsesThem() = differingSet(pounds = true)

    private fun differingSet(pounds: Boolean) {
        // Given: set 3 of the bench press differs, named from the catalogue
        val sets = { third: Int ->
            (0..3).joinToString(",") { i ->
                val weight = if (i == 2) third else 80
                """{"id":"s$i","setIndex":$i,"setType":"WORKING","reps":6,"weightKg":$weight,"perSide":false,"completed":true}"""
            }
        }
        val copy = { third: Int, stamp: String ->
            """{"routineId":"r1","performedOn":"2026-11-11","status":"DRAFT",$stamp,"exercises":[""" +
                """{"id":"x1","exerciseId":"e1","orderIndex":0,"kind":"STRENGTH","bodyweight":false,"sets":[${sets(
                    third,
                )}]}]}"""
        }
        runBlocking {
            db.mirror().upsert(
                listOf(MirrorEntity("EXERCISE", "e1", "t", null, """{"name":"Bench press","equipment":"barbell"}""")),
            )
        }
        if (pounds) {
            runBlocking {
                com.reprise.app.settings
                    .Preferences(db.prefs())
                    .setUnit(com.reprise.core.units.WeightUnit.LB)
            }
        }
        conflict(
            local = copy(83, "\"clientUpdatedAt\":\"2026-11-11T18:42:00Z\""),
            server = copy(80, "\"updatedAt\":\"2026-11-11T19:05:00Z\""),
        )

        // When
        show()

        // Then: frame 07's line on both cards
        // In the account's unit
        val unit = if (pounds) com.reprise.core.units.WeightUnit.LB else com.reprise.core.units.WeightUnit.KG
        compose.awaitText("${com.reprise.core.units.formatWeight(83.0, unit)} × 6")
        compose.onNodeWithText("${com.reprise.core.units.formatWeight(80.0, unit)} × 6").assertExists()
        assertEquals(2, compose.onAllNodes(hasText("Bench press, set 3")).fetchSemanticsNodes().size)
    }
}
