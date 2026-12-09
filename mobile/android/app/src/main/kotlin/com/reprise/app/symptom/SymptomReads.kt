package com.reprise.app.symptom

import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.core.MirrorRow
import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.formatIsoDay
import com.reprise.core.symptom.SymptomLink
import com.reprise.core.symptom.diaryEntries
import com.reprise.core.symptom.diaryIssues
import com.reprise.core.text
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private const val WAITING = "UNRESOLVED_REFERENCE"

/** Open issues first as the diary orders them, and the resolved ones. */
data class DiaryIssues(
    val open: List<MirrorRow>,
    val resolved: List<MirrorRow>,
)

/** What the FocusView note reads: every live entry and issue (`reminderFor` filters them). */
data class ReminderInputs(
    val entries: List<MirrorRow>,
    val issues: List<MirrorRow>,
)

enum class BrokenStatus { OK, BROKEN, NOT_ACCEPTED_YET }

/** [links] are the ones that cannot be pushed as they stand; empty unless [status] is [BrokenStatus.BROKEN]. */
data class BrokenLinks(
    val status: BrokenStatus,
    val links: List<SymptomLink>,
    val deletedSession: Boolean = false,
)

internal data class SymptomChoices(
    val sessions: List<Pair<String, String>> = emptyList(),
    val exercises: List<Pair<String, String>> = emptyList(),
    val issues: DiaryIssues = DiaryIssues(emptyList(), emptyList()),
)

private data class Known(
    val entry: MirrorRow?,
    val sessions: Set<String>,
    val issues: Set<String>,
    val exercises: Set<String>,
)

/** The diary's live lists, over the mirror and the outbox. Port of `queries.ts` and `diary.ts`. */
class SymptomReads(
    private val reads: MirrorReads,
    private val db: RepriseDatabase,
) {
    fun issues(): Flow<DiaryIssues> =
        reads.rows("SYMPTOM_ISSUE").map { (rows) ->
            diaryIssues(rows).partition { it.data.text("resolvedOn") == null }.let { DiaryIssues(it.first, it.second) }
        }

    fun entries(): Flow<List<MirrorRow>> = reads.rows("SYMPTOM_ENTRY").map { (rows) -> diaryEntries(rows, null, null) }

    internal suspend fun entry(id: String): SymptomEntryPayload? =
        reads
            .rows("SYMPTOM_ENTRY")
            .first()
            .items
            .firstOrNull { it.id == id }
            ?.data
            ?.asEntry(id)

    internal fun editorChoices(): Flow<SymptomChoices> =
        combine(
            reads.rows("WORKOUT_SESSION"),
            reads.routines(includeArchived = true),
            reads.rows("EXERCISE"),
            issues(),
        ) { sessions, routines, exercises, issues ->
            val names = routines.associate { it.id to it.data.text("name") }
            SymptomChoices(
                sessions =
                    sessions.items.sortedByDescending { it.data.text("performedOn") }.map { session ->
                        val day = session.data.text("performedOn")?.let(::formatIsoDay) ?: session.id
                        val name = names[session.data.text("routineId")] ?: "Session"
                        session.id to "$day · $name"
                    },
                exercises =
                    exercises.items
                        .map { it.id to (it.data.text("name") ?: it.id) }
                        .sortedWith(compareBy(NAME_ORDER) { it.second }),
                issues = issues,
            )
        }

    fun reminderInputs(): Flow<ReminderInputs> =
        combine(reads.rows("SYMPTOM_ENTRY"), reads.rows("SYMPTOM_ISSUE")) { entries, issues ->
            ReminderInputs(entries.items, issues.items)
        }

    /** Entries parked behind a reference the server could not resolve. */
    fun waitingIds(): Flow<Set<String>> = db.outbox().observeIdsWaitingOn("SYMPTOM_ENTRY", WAITING).map { it.toSet() }

    /** As `useBrokenLinks`: only a waiting entry can be broken; a link is broken when its row is gone or dead-lettered. */
    fun brokenLinks(symptomId: String): Flow<BrokenLinks> {
        val known =
            combine(
                reads.rows("SYMPTOM_ENTRY"),
                reads.rows("WORKOUT_SESSION"),
                reads.rows("SYMPTOM_ISSUE"),
                reads.rows("EXERCISE"),
            ) { entries, sessions, issues, exercises ->
                Known(
                    entries.items.firstOrNull { it.id == symptomId },
                    sessions.items.map { it.id }.toSet(),
                    issues.items.map { it.id }.toSet(),
                    exercises.items.map { it.id }.toSet(),
                )
            }
        return combine(
            known,
            db.outbox().observe("SYMPTOM_ENTRY", symptomId),
            db.deadLetters().observe(),
        ) { k, queued, dead ->
            val entry = k.entry
            if (entry == null || queued?.waitingOn != WAITING) return@combine BrokenLinks(BrokenStatus.OK, emptyList())
            val deadIds = dead.map { it.entityType to it.entityId }.toSet()
            val links =
                buildList {
                    entry.data.text("relatedSessionId")?.let {
                        if (it !in k.sessions || ("WORKOUT_SESSION" to it) in deadIds) add(SymptomLink.SESSION)
                    }
                    entry.data.text("relatedExerciseId")?.let { if (it !in k.exercises) add(SymptomLink.EXERCISE) }
                    entry.data.text("issueId")?.let {
                        if (it !in k.issues || ("SYMPTOM_ISSUE" to it) in deadIds) add(SymptomLink.ISSUE)
                    }
                }
            BrokenLinks(
                if (links.isEmpty()) BrokenStatus.NOT_ACCEPTED_YET else BrokenStatus.BROKEN,
                links,
                deletedSession = entry.data.text("relatedSessionId")?.let { it !in k.sessions } == true,
            )
        }
    }
}
