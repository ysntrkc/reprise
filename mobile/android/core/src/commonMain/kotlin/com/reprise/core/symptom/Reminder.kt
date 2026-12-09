package com.reprise.core.symptom

import com.reprise.core.MirrorRow
import com.reprise.core.dayNumber
import com.reprise.core.exercise.jsTrim
import com.reprise.core.parseIsoDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/*
 * The FocusView note, ported from the web's `features/symptom/reminder.ts`: which entry reminds a
 * person of a niggle on an exercise, and how the note reads. Entries and issues are mirrored rows.
 */

/** Days back a standalone entry (one with no live issue) still reminds. */
private const val STANDALONE_WINDOW_DAYS = 13

data class Reminder(
    val entry: MirrorRow,
    val issueTitle: String?,
    val otherCount: Int,
    val daysAgo: Long,
)

private class Candidate(
    val entry: MirrorRow,
    val issueTitle: String?,
    val daysAgo: Long,
)

private fun MirrorRow.str(key: String): String? = (data[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

private fun concerns(
    exercise: ExerciseLinkable,
    entry: MirrorRow,
): Boolean {
    val id = exercise.exerciseId
    if (id != null && jsTrim(id).isNotEmpty()) return entry.str("relatedExerciseId") == id
    val name = exercise.customName ?: return false
    val card = jsTrim(name).lowercase()
    val other = entry.str("customExerciseName")?.let(::jsTrim)?.lowercase()
    return card.isNotEmpty() && other == card
}

/** The note for [exercise]: the newest entry that still reminds, with how many others do too. */
fun reminderFor(
    exercise: ExerciseLinkable,
    entries: List<MirrorRow>,
    issues: List<MirrorRow>,
    sessionId: String,
    performedOn: String,
): Reminder? {
    val today = dayNumber(parseIsoDate(performedOn) ?: return null)
    val candidates =
        entries
            .filter { it.deletedAt == null && concerns(exercise, it) && it.str("relatedSessionId") != sessionId }
            .mapNotNull { entry ->
                val daysAgo =
                    today - dayNumber(parseIsoDate(entry.str("occurredOn").orEmpty()) ?: return@mapNotNull null)
                if (daysAgo < 0) return@mapNotNull null
                val issueId = entry.str("issueId")?.takeIf { jsTrim(it).isNotEmpty() }
                val issue = issueId?.let { id -> issues.firstOrNull { it.id == id } }?.takeIf { it.deletedAt == null }
                when {
                    issue == null -> if (daysAgo <= STANDALONE_WINDOW_DAYS) Candidate(entry, null, daysAgo) else null
                    issue.str("resolvedOn") != null -> null
                    else -> Candidate(entry, issue.str("title")?.takeIf { jsTrim(it).isNotEmpty() }, daysAgo)
                }
            }.sortedWith(
                compareByDescending<Candidate> { it.entry.str("occurredOn").orEmpty() }
                    .thenByDescending { it.entry.updatedAt.orEmpty() },
            )
    val winner = candidates.firstOrNull() ?: return null
    return Reminder(winner.entry, winner.issueTitle, candidates.size - 1, winner.daysAgo)
}

/** "⚠ Left knee · severity 6 · 3 days ago · Knee recovery (+2 more)". */
fun formatReminderNote(reminder: Reminder): String {
    val ago =
        when (reminder.daysAgo) {
            0L -> "today"
            1L -> "yesterday"
            else -> "${reminder.daysAgo} days ago"
        }
    val entry = reminder.entry
    val severity = (entry.data.getValue("severity") as JsonPrimitive).content
    return buildString {
        append("⚠ ${regionLabel(entry.str("bodyRegion").orEmpty())} · severity $severity · $ago")
        reminder.issueTitle?.let { append(" · $it") }
        if (reminder.otherCount > 0) append(" (+${reminder.otherCount} more)")
    }
}
