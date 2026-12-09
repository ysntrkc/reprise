package com.reprise.app.symptom

import androidx.lifecycle.ViewModel
import com.reprise.core.MirrorRow
import com.reprise.core.stats.ChartPoint
import com.reprise.core.stats.RangePreset
import com.reprise.core.stats.StatsRange
import com.reprise.core.stats.queryBounds
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.symptom.dayGroups
import com.reprise.core.symptom.diaryEntries
import com.reprise.core.symptom.entriesInRange
import com.reprise.core.symptom.severityPoints
import com.reprise.core.todayIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val INITIAL_RANGE = StatsRange.Preset(RangePreset.THREE_MONTHS)

private data class DiaryFilters(
    val region: String? = null,
    val issueId: String? = null,
    val range: StatsRange = INITIAL_RANGE,
)

internal data class DiaryState(
    val issues: DiaryIssues,
    val groups: List<Pair<String, List<MirrorRow>>>,
    val entryCount: Int,
    val region: String?,
    val issueId: String?,
    val range: StatsRange,
    val points: List<ChartPoint>,
    val closeError: String?,
    val deleteError: String?,
    val waitingIds: Set<String> = emptySet(),
)

internal class DiaryViewModel(
    private val reads: SymptomReads,
    private val writes: SymptomWrites,
    private val clock: () -> Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private val filters = MutableStateFlow(DiaryFilters())
    private val closeError = MutableStateFlow<String?>(null)
    private val deleteError = MutableStateFlow<String?>(null)

    val linkChoices = reads.editorChoices()
    private val entryWrites = Mutex()

    fun brokenLinks(id: String) = reads.brokenLinks(id)

    private val diary =
        combine(
            reads.issues(),
            reads.entries(),
            filters,
            closeError,
            deleteError,
        ) { issues, entries, selection, error, delete ->
            val matching =
                if (selection.region == null && selection.issueId == null) {
                    entries
                } else {
                    diaryEntries(entries, selection.region, selection.issueId)
                }
            val visible =
                if (selection.region == null) {
                    matching
                } else {
                    val bounds = queryBounds(selection.range, todayIn(clock().toJavaInstant(), zone))
                    entriesInRange(matching, bounds.from, bounds.to)
                }
            val points =
                if (selection.region == null) {
                    emptyList()
                } else {
                    severityPoints(visible).filter { it.value.isFinite() }.map { ChartPoint(it.date, it.value) }
                }
            DiaryState(
                issues,
                dayGroups(visible),
                visible.size,
                selection.region,
                selection.issueId,
                selection.range,
                points,
                error,
                delete,
            )
        }

    val state = combine(diary, reads.waitingIds()) { state, waiting -> state.copy(waitingIds = waiting) }

    fun selectRegion(region: String?) {
        filters.update { it.copy(region = region, range = if (region == null) INITIAL_RANGE else it.range) }
    }

    fun selectIssue(id: String?) {
        filters.update { it.copy(issueId = id) }
    }

    fun selectRange(range: StatsRange) {
        filters.update { it.copy(range = range) }
    }

    suspend fun closeIssue(id: String) =
        write(closeError, "Could not update issue.") { writes.closeIssue(id, clock()) is SymptomResult.Saved }

    suspend fun reopenIssue(id: String) =
        write(closeError, "Could not update issue.") { writes.reopenIssue(id, clock()) is SymptomResult.Saved }

    suspend fun deleteIssue(id: String) =
        write(closeError, "Could not delete issue.") {
            writes.deleteIssue(id, clock())
            true
        }

    suspend fun deleteEntry(id: String) =
        entryWrites.withLock {
            write(deleteError, "Could not delete symptom.") {
                writes.deleteEntry(id, clock())
                true
            }
        }

    suspend fun removeLink(
        id: String,
        link: SymptomLink,
    ) = entryWrites.withLock {
        write(deleteError, "Could not remove link.") { writes.removeLink(id, link, clock()) is SymptomResult.Saved }
    }

    suspend fun chooseLink(
        id: String,
        link: SymptomLink,
        target: String,
    ) = entryWrites.withLock {
        write(
            deleteError,
            "Could not update link.",
        ) { writes.chooseLink(id, link, target, clock()) is SymptomResult.Saved }
    }

    private suspend fun write(
        error: MutableStateFlow<String?>,
        message: String,
        action: suspend () -> Boolean,
    ) {
        error.value = null
        try {
            if (!action()) error.value = message
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error.value = message
        }
    }
}
