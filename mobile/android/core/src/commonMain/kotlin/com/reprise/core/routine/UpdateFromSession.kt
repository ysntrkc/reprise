package com.reprise.core.routine

import com.reprise.core.parseMillis
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SetType
import com.reprise.core.session.clearDangling
import kotlin.math.max

data class EntryChange(
    val added: Boolean,
    val setsFrom: Double? = null,
    val setsTo: Double? = null,
)

data class RoutineUpdate(
    val draft: RoutineDraft,
    val changes: Map<String, EntryChange>,
    val removed: List<RoutineEntry>,
    val unchanged: Boolean,
    val empty: Boolean,
)

private fun key(
    exerciseId: String?,
    customName: String?,
): String = if (exerciseId != null) "id:$exerciseId" else "custom:${customName ?: "undefined"}"

/** The web picks optional non-null fields, while always spelling out the two nullable keys. */
private fun picked(entry: RoutineEntry): RoutineEntry = entry.copy(nullFields = setOf("exerciseId", "supersetGroup"))

private fun keptEntry(
    routine: RoutineEntry,
    session: SessionExercise,
): RoutineEntry {
    val kept = picked(routine).copy(supersetGroup = session.supersetGroup)
    val count = session.sets.count { it.setType != SetType.WARMUP }
    return if (kept.targetSets != null && count > 0) resizeSets(kept, count) else kept
}

/** Group keys may change when the same pair is relinked; the first entry identifies its shape. */
private fun groupShape(entries: List<RoutineEntry>): List<String?> {
    val shape = mutableListOf<String?>()
    entries.forEachIndexed { index, entry ->
        shape +=
            when {
                entry.supersetGroup == null -> null
                entries.getOrNull(index - 1)?.supersetGroup == entry.supersetGroup -> shape[index - 1]
                else -> entry.id
            }
    }
    return shape
}

private fun dense(entries: List<RoutineEntry>): List<RoutineEntry> =
    entries.mapIndexed { index, entry -> entry.copy(orderIndex = index) }

/** Session structure wins; kept entries retain their plan, and only new entries derive reps/rest. */
fun planRoutineUpdate(
    routine: RoutineDraft,
    session: Session,
    mint: () -> String,
): RoutineUpdate {
    val originalEntries = routine.exercises.sortedBy { it.orderIndex }
    val unmatched =
        originalEntries
            .groupBy { key(it.exerciseId, it.customName) }
            .mapValues { it.value.toMutableList() }
    val changes = linkedMapOf<String, EntryChange>()
    val merged =
        session.exercises.sortedBy { it.orderIndex }.map { entry ->
            val match = unmatched[key(entry.exerciseId, entry.customName)]?.removeFirstOrNull()
            if (match == null) {
                val id = mint()
                changes[id] = EntryChange(added = true)
                composeEntry(entry).copy(id = id)
            } else {
                val kept = keptEntry(match, entry)
                if (match.targetSets != null && kept.targetSets != match.targetSets) {
                    changes[kept.id] = EntryChange(false, match.targetSets, kept.targetSets)
                }
                kept
            }
        }
    val exercises = clearDangling(dense(merged))
    val keptIds = exercises.map { it.id }.toSet()
    val removed = originalEntries.filter { it.id !in keptIds }.map(::picked)
    val original = clearDangling(dense(originalEntries.map(::picked)))
    val unchanged =
        removed.isEmpty() && changes.isEmpty() && exercises.map { it.id } == original.map { it.id } &&
            groupShape(exercises) == groupShape(original)
    return RoutineUpdate(routine.copy(exercises = exercises), changes, removed, unchanged, exercises.isEmpty())
}

/** These clocks warn only: they never block the version-checked write. */
fun routineChangedSince(
    updatedAt: String,
    clientUpdatedAt: String?,
    session: Session,
): Boolean {
    val started = session.startedAt ?: session.completedAt ?: return false
    val changed = max(parseMillis(updatedAt), parseMillis(clientUpdatedAt ?: updatedAt))
    return changed > parseMillis(started)
}
