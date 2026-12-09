package com.reprise.app.symptom

import com.reprise.app.data.db.MirrorEntity
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.mutation
import com.reprise.app.data.db.toEntity
import com.reprise.app.session.data.MirrorReads
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.RangePreset
import com.reprise.core.stats.StatsRange
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.text
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneOffset
import kotlin.time.Instant

private const val KNEE = "KNEE_LEFT"
private const val ISSUE = "018f0000-0000-7000-8000-000000000001"

@RunWith(RobolectricTestRunner::class)
class DiaryViewModelTest {
    private val db = inMemoryDb()
    private val outbox = OutboxRepository(db)
    private val model =
        DiaryViewModel(
            SymptomReads(MirrorReads(db.mirror()), db),
            SymptomWrites(db, outbox, syncNow = {}, todayOf = { "2026-11-25" }),
            clock = { Instant.parse("2026-11-25T10:00:00Z") },
            zone = ZoneOffset.UTC,
        )

    @After
    fun tearDown() = db.close()

    @Test
    fun should_removeTheEntryAndQueueADelete_when_deletedOffline() =
        runBlocking {
            // Given
            seedEntries()

            // When
            model.deleteEntry("recent-a")

            // Then
            val queued = db.outbox().allOrdered().single()
            assertEquals("recent-a", queued.entityId)
            assertEquals("DELETE", queued.operation)
            assertTrue(
                model.state
                    .first()
                    .groups
                    .flatMap { it.second }
                    .none { it.id == "recent-a" },
            )
        }

    @Test
    fun should_showAllDaysNewestFirst_when_noRegionIsSelected() =
        runBlocking {
            // Given
            seedEntries()

            // When
            val state = model.state.first()

            // Then
            assertNull(state.region)
            assertEquals(listOf("2026-11-24", "2026-11-21", "2026-06-01"), state.groups.map { it.first })
            assertEquals(
                listOf("recent-a", "recent-b"),
                state.groups
                    .first()
                    .second
                    .map { it.id },
            )
            assertEquals(4, state.entryCount)
            assertEquals(emptyList<ChartPoint>(), state.points)
        }

    @Test
    fun should_applyRegionIssueAndRangeTogether_when_theFiltersChange() =
        runBlocking {
            // Given
            seedEntries()

            // When
            model.selectRegion(KNEE)

            // Then
            assertEquals(StatsRange.Preset(RangePreset.THREE_MONTHS), model.state.first().range)
            assertEquals(listOf(ChartPoint("2026-11-24", 6.0)), model.state.first().points)
            model.selectRange(StatsRange.Preset(RangePreset.ONE_YEAR))
            assertEquals(
                listOf("2026-06-01", "2026-11-24"),
                model.state
                    .first()
                    .points
                    .map { it.date },
            )
            model.selectIssue(ISSUE)
            assertEquals(listOf(ChartPoint("2026-11-24", 4.0)), model.state.first().points)
            model.selectRange(StatsRange.Custom("2026-11-21", "2026-11-21"))
            assertEquals(0, model.state.first().entryCount)
            model.selectRange(StatsRange.Preset(RangePreset.ALL))
            assertEquals(1, model.state.first().entryCount)
            model.selectRegion(null)
            assertEquals(2, model.state.first().entryCount)
            model.selectRegion(KNEE)
            assertEquals(StatsRange.Preset(RangePreset.THREE_MONTHS), model.state.first().range)
            model.selectIssue(null)
            assertEquals(2, model.state.first().entryCount)
        }

    @Test
    fun should_moveTheIssueToResolvedAndQueueItsDate_when_closedOffline() =
        runBlocking {
            // Given
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "SYMPTOM_ISSUE",
                        ISSUE,
                        "2026-11-24T10:00:00Z",
                        null,
                        """{"title":"Knee","openedOn":"2026-11-24","version":2}""",
                    ),
                ),
            )
            assertEquals(
                listOf(ISSUE),
                model.state
                    .first()
                    .issues.open
                    .map { it.id },
            )

            // When
            model.closeIssue(ISSUE)

            // Then
            val issues = model.state.first().issues
            assertEquals(emptyList<String>(), issues.open.map { it.id })
            assertEquals(
                "2026-11-25",
                issues.resolved
                    .single()
                    .data
                    .text("resolvedOn"),
            )
            assertEquals(2, outbox.pendingFor("SYMPTOM_ISSUE", ISSUE)?.baseVersion)
        }

    @Test
    fun should_showAnErrorWithoutQueueing_when_closingFails() =
        runBlocking {
            // Given a missing issue and an issue whose opening date is after today's date
            db.mirror().upsert(
                listOf(
                    MirrorEntity(
                        "SYMPTOM_ISSUE",
                        ISSUE,
                        "2026-11-24T10:00:00Z",
                        null,
                        """{"title":"Knee","openedOn":"2026-11-26","version":2}""",
                    ),
                ),
            )

            // When / Then
            model.closeIssue("missing")
            assertEquals("Could not update issue.", model.state.first().closeError)
            model.closeIssue(ISSUE)
            val state = model.state.first()
            assertEquals("Could not update issue.", state.closeError)
            assertEquals(
                ISSUE,
                state.issues.open
                    .single()
                    .id,
            )
            assertNull(outbox.pendingFor("SYMPTOM_ISSUE", ISSUE))
        }

    @Test
    fun should_exposeOnlyParkedIdsAndReportAnError_when_aRepairCannotBeWritten() =
        runBlocking {
            // Given
            seedEntries()
            db.outbox().put(
                mutation("recent-a", entityType = "SYMPTOM_ENTRY", waitingOn = "UNRESOLVED_REFERENCE").toEntity(),
            )
            db.outbox().put(mutation("recent-b", entityType = "SYMPTOM_ENTRY").toEntity())

            // When
            model.chooseLink("missing", SymptomLink.SESSION, ISSUE)

            // Then
            val state = model.state.first()
            assertEquals(setOf("recent-a"), state.waitingIds)
            assertEquals("Could not update link.", state.deleteError)
            assertNull(outbox.pendingFor("SYMPTOM_ENTRY", "missing"))
        }

    private suspend fun seedEntries() =
        db.mirror().upsert(
            listOf(
                entry("recent-a", "2026-11-24", KNEE, 4, ISSUE, hour = "11"),
                entry("recent-b", "2026-11-24", KNEE, 6),
                entry("back", "2026-11-21", "LOWER_BACK", 2, ISSUE),
                entry("old", "2026-06-01", KNEE, 8),
            ),
        )

    private fun entry(
        id: String,
        date: String,
        region: String,
        severity: Int,
        issue: String? = null,
        hour: String = "10",
    ): MirrorEntity {
        val issueJson = issue?.let { "\"$it\"" } ?: "null"
        return MirrorEntity(
            "SYMPTOM_ENTRY",
            id,
            "${date}T$hour:00:00Z",
            null,
            """{"occurredOn":"$date","bodyRegion":"$region","severity":$severity,"issueId":$issueJson}""",
        )
    }
}
