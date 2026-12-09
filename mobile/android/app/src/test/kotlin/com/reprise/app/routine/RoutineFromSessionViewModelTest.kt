package com.reprise.app.routine

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.reprise.app.auth.await
import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import com.reprise.app.session.screen.exercise
import com.reprise.app.session.screen.session
import com.reprise.app.session.screen.set
import com.reprise.app.session.screen.uuid
import com.reprise.core.MirrorRow
import com.reprise.core.session.SessionStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class RoutineFromSessionViewModelTest {
    @get:Rule val compose = createComposeRule()
    private val db = inMemoryDb()
    private val outbox = OutboxRepository(db)
    private val drafts = RoutineDraftStore(db.prefs())
    private val now = Instant.parse("2026-11-14T18:30:00Z")
    private val model = RoutineFromSessionViewModel(RoutineWrites(db, outbox, syncNow = {}), drafts) { now }
    private val id = uuid(701)
    private val completed =
        session(
            exercise(
                1,
                0,
                listOf(set(21, reps = 5, completed = true), set(22, reps = 5, completed = true)),
                customName = "Deadlift",
            ),
            startedAt = "2026-11-14T14:00:00Z",
            status = SessionStatus.COMPLETED,
            routineId = id,
        )
    private val target =
        MirrorRow(
            id,
            Json
                .parseToJsonElement(
                    """{"name":"Pull A","clientUpdatedAt":"2026-11-14T15:00:00Z","exercises":[
                {"id":"${uuid(702)}","orderIndex":0,"customName":"Deadlift","kind":"STRENGTH","targetSets":1}
            ]}""",
                ).jsonObject,
            version = 2,
            updatedAt = "2026-11-14T12:00:00Z",
        )

    @After
    fun tearDown() {
        model.stop()
        db.close()
    }

    @Test
    fun should_validateTheNameAndQueueTheSave_when_theUserConfirmsOffline() {
        // Given
        model.open(completed)
        assertEquals("Session of 2026-11-14", model.name)
        model.changeName(" \t ")
        var route: Triple<String, String, Boolean>? = null
        val open = { routine: String, day: String, updated: Boolean -> route = Triple(routine, day, updated) }

        // When / Then: an all-whitespace name has no write.
        model.submit(open)
        assertTrue(model.nameError)
        assertNull(route)
        assertTrue(runBlocking { db.outbox().allOrdered().isEmpty() })

        // When / Then: the navigation callback runs after the offline write.
        model.changeName("New routine")
        model.submit(open)
        compose.await { route != null }
        val result = checkNotNull(route)
        assertEquals("2026-11-14", result.second)
        assertFalse(result.third)
        assertEquals(
            result.first,
            runBlocking {
                db
                    .outbox()
                    .allOrdered()
                    .single()
                    .entityId
            },
        )
        assertNull(model.preview)
    }

    @Test
    fun should_warnAndPreserveThePreviewVersion_when_aRoutineWasEditedLocally() {
        // Given
        runBlocking {
            db.mirror().upsert(listOf(MirrorEntity("ROUTINE", id, now.toString(), null, target.data.toString())))
            drafts.write(
                id,
                com.reprise.core.routine
                    .RoutineDraft("Unsaved"),
                2,
            )
        }

        // When
        model.open(completed, target)
        compose.await { model.draftReady }

        // Then
        assertTrue(model.hasDraft)
        assertTrue(model.preview!!.changedSince)
        assertTrue(model.preview!!.writable)
        var route: Triple<String, String, Boolean>? = null
        model.submit { routine, day, updated -> route = Triple(routine, day, updated) }
        compose.await { route != null }
        assertEquals(Triple(id, "2026-11-14", true), route)
        assertEquals(2, runBlocking { outbox.pendingFor("ROUTINE", id) }?.baseVersion)
        assertNull(runBlocking { drafts.read(id) })
    }

    @Test
    fun should_showAnUpdateError_when_theMirroredRoutineHasAnUnknownKind() {
        // Given
        val badTarget =
            target.copy(
                data = Json.parseToJsonElement(target.data.toString().replace("STRENGTH", "FUTURE")).jsonObject,
            )
        compose.setContent { RoutineFromSessionSheet(model, emptyMap(), null) { _, _, _ -> } }

        // When
        model.open(completed, badTarget)

        // Then
        val message = "Could not update the routine on this phone. Try again."
        assertEquals(message, model.error)
        assertNull(model.preview)
        compose.onNodeWithText(message).assertExists()
        compose.onNodeWithText("Close").performClick()
        assertNull(model.error)
    }

    @Test
    fun should_makeEmptyAndUnchangedPlansReadOnly_when_theSessionCannotChangeTheRoutine() {
        // Given / When
        model.open(completed.copy(exercises = emptyList()), target)

        // Then
        assertTrue(model.preview!!.plan!!.empty)
        assertFalse(model.preview!!.writable)
        model.close()

        // When / Then
        val exact = completed.copy(exercises = completed.exercises.map { it.copy(sets = it.sets.take(1)) })
        model.open(exact, target)
        assertTrue(model.preview!!.plan!!.unchanged)
        assertFalse(model.preview!!.writable)
        assertFalse(model.hasDraft)
        assertTrue(runBlocking { db.outbox().allOrdered().isEmpty() })
    }
}
