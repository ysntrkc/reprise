package com.reprise.app.symptom

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.symptom.ExerciseLinkable
import com.reprise.core.symptom.SymptomPrefill
import com.reprise.core.symptom.sessionPrefill
import com.reprise.core.text
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import kotlin.time.Instant

internal class SymptomEditorRig {
    val db = inMemoryDb()
    private val reads = SymptomReads(MirrorReads(db.mirror()), db)
    private val now = Instant.parse("2026-11-26T01:00:00Z")
    private val zone = ZoneId.of("America/Los_Angeles")
    private val writes = SymptomWrites(db, OutboxRepository(db), syncNow = {}, todayOf = { "2026-11-25" })

    fun model(
        id: String? = null,
        prefill: SymptomPrefill? = null,
    ) = SymptomEditorViewModel(id, reads, writes, clock = { now }, zone = zone, prefill = prefill)

    suspend fun seedLinks() {
        db.mirror().upsert(
            listOf(
                row("ROUTINE", "routine", """{"name":"Push A"}"""),
                row("WORKOUT_SESSION", SESSION, """{"performedOn":"2026-11-25","routineId":"routine"}"""),
                row("EXERCISE", EXERCISE, """{"name":"Bench press"}"""),
                row("SYMPTOM_ISSUE", LINKED, """{"title":"Patellar tendon","resolvedOn":"2026-11-24"}"""),
                row("SYMPTOM_ISSUE", "open", """{"title":"Stiff ankle"}"""),
                row("SYMPTOM_ISSUE", "resolved", """{"title":"Other resolved issue","resolvedOn":"2026-11-20"}"""),
            ),
        )
    }

    suspend fun seedEntry() {
        db.mirror().upsert(
            listOf(
                row(
                    "SYMPTOM_ENTRY",
                    ENTRY,
                    """{"version":3,"occurredOn":"2026-11-24","bodyRegion":"KNEE_LEFT","severity":4,
                    "description":"Sharp on descent","issueId":"$LINKED","relatedSessionId":"$SESSION",
                    "relatedExerciseId":"$EXERCISE"}""",
                ),
            ),
        )
    }

    private fun row(
        type: String,
        id: String,
        data: String,
    ) = MirrorEntity(type, id, "2026-11-24T12:00:00Z", null, data)

    companion object {
        const val ENTRY = "018f0000-0000-7000-8000-000000000001"
        const val LINKED = "018f0000-0000-7000-8000-000000000002"
        const val SESSION = "018f0000-0000-7000-8000-000000000003"
        const val EXERCISE = "018f0000-0000-7000-8000-000000000004"
    }
}

@RunWith(RobolectricTestRunner::class)
class SymptomEditorViewModelTest {
    private val rig = SymptomEditorRig()

    @After
    fun tearDown() = rig.db.close()

    @Test
    fun should_defaultToTheDeviceDayAndClampSeverity_when_steppingPastEitherLimit() {
        // Given
        val model = rig.model()
        assertEquals(
            "2026-11-25",
            model.draft.value
                ?.entry
                ?.occurredOn,
        )

        // When / Then
        model.stepSeverity(-1)
        assertEquals(
            0,
            model.draft.value
                ?.entry
                ?.severity,
        )
        repeat(12) { model.stepSeverity(1) }
        assertEquals(
            10,
            model.draft.value
                ?.entry
                ?.severity,
        )
    }

    @Test
    fun should_keepExerciseAndNameExclusive_when_theOtherFieldIsUnavailable() {
        // Given
        val model = rig.model()
        model.setExerciseName("Floor press")

        // When / Then
        model.setExercise(SymptomEditorRig.EXERCISE)
        assertNull(
            model.draft.value
                ?.entry
                ?.relatedExerciseId,
        )
        model.setExerciseName("")
        model.setExercise(SymptomEditorRig.EXERCISE)
        model.setExerciseName("Floor press")
        assertNull(
            model.draft.value
                ?.entry
                ?.customExerciseName,
        )
        assertEquals(
            SymptomEditorRig.EXERCISE,
            model.draft.value
                ?.entry
                ?.relatedExerciseId,
        )
    }

    @Test
    fun should_queueTheIssueBeforeItsEntry_when_creatingBothOffline() =
        runBlocking {
            // Given
            val model = rig.model()
            model.setRegion("KNEE_LEFT")
            model.selectIssue(null, newIssue = true)
            model.setIssueTitle("Patellar tendon")
            model.setIssueRegion("KNEE_LEFT")

            // When
            model.save()

            // Then
            val (issue, entry) = rig.db.outbox().allOrdered()
            assertEquals("SYMPTOM_ISSUE", issue.entityType)
            assertEquals("SYMPTOM_ENTRY", entry.entityType)
            val saved = checkNotNull(rig.db.mirror().get("SYMPTOM_ENTRY", entry.entityId))
            assertEquals(issue.entityId, Json.parseToJsonElement(saved.data).jsonObject.text("issueId"))
            assertEquals(entry.entityId, model.draft.value?.savedId)
        }

    @Test
    fun should_keepDraftAndWriteNothing_when_coreRejectsTheFields() =
        runBlocking {
            // Given
            val model = rig.model()
            model.setDate("2026-11-26")
            model.selectIssue(null, newIssue = true)

            // When
            model.save()

            // Then
            assertEquals(
                mapOf(
                    "occurredOn" to "Date must not be in the future",
                    "bodyRegion" to "Required",
                    "issue.title" to "A title is required",
                ),
                model.draft.value?.errors,
            )
            assertNull(model.draft.value?.savedId)
            assertTrue(
                rig.db
                    .outbox()
                    .allOrdered()
                    .isEmpty(),
            )
        }

    @Test
    fun should_preserveTheEditVersionAndLoadedLinks_when_savingTheMirroredEntry() =
        runBlocking {
            // Given
            rig.seedEntry()
            rig.seedLinks()
            val model = rig.model(SymptomEditorRig.ENTRY)
            model.load()
            val original = checkNotNull(model.draft.value).entry
            assertEquals("2026-11-24", original.occurredOn)
            assertEquals("KNEE_LEFT", original.bodyRegion)
            assertEquals(4, original.severity)
            assertEquals("Sharp on descent", original.description)
            assertEquals(SymptomEditorRig.LINKED, original.issueId)
            assertEquals(SymptomEditorRig.SESSION, original.relatedSessionId)
            assertEquals(SymptomEditorRig.EXERCISE, original.relatedExerciseId)
            assertEquals(
                "25 Nov 2026 · Push A",
                model.choices
                    .first()
                    .sessions
                    .single()
                    .second,
            )

            // When
            model.setDescription("Edited offline")
            model.load()
            model.save()

            // Then
            val queued =
                rig.db
                    .outbox()
                    .allOrdered()
                    .single()
            assertEquals(3, queued.baseVersion)
            assertEquals(SymptomEditorRig.ENTRY, queued.entityId)
            val saved = checkNotNull(rig.db.mirror().get("SYMPTOM_ENTRY", queued.entityId))
            assertEquals("Edited offline", Json.parseToJsonElement(saved.data).jsonObject.text("description"))
        }

    @Test
    fun should_useTheSessionDraftValuesAndCapDescription_when_new() {
        // Given
        val name = "A".repeat(120)
        val prefill = sessionPrefill(SymptomEditorRig.SESSION, "2026-11-24", ExerciseLinkable(customName = name))
        val model = rig.model(prefill = prefill)

        // When
        model.setDescription("B".repeat(2001))

        // Then
        val entry = checkNotNull(model.draft.value).entry
        assertEquals("2026-11-24", entry.occurredOn)
        assertEquals(SymptomEditorRig.SESSION, entry.relatedSessionId)
        assertEquals(name, entry.customExerciseName)
        assertEquals(2000, entry.description?.length)
    }

    @Test
    fun should_keepTheEditsAndExplainTheFailure_when_theMirrorRowIsRemovedBeforeSave() =
        runBlocking {
            // Given
            rig.seedEntry()
            val model = rig.model(SymptomEditorRig.ENTRY)
            model.load()
            model.setDescription("Edited offline")
            rig.db.mirror().delete("SYMPTOM_ENTRY", SymptomEditorRig.ENTRY)

            // When
            model.save()

            // Then
            assertEquals(
                "Edited offline",
                model.draft.value
                    ?.entry
                    ?.description,
            )
            assertEquals("Could not save symptom.", model.draft.value?.saveError)
            assertNull(model.draft.value?.savedId)
            assertTrue(
                rig.db
                    .outbox()
                    .allOrdered()
                    .isEmpty(),
            )
        }

    @Test
    fun should_leaveTheDraftMissing_when_theEntryNoLongerExists() =
        runBlocking {
            // Given / When
            val model = rig.model(SymptomEditorRig.ENTRY)
            model.load()

            // Then
            assertNull(model.draft.value)
            assertTrue(model.missing.value)
        }
}
