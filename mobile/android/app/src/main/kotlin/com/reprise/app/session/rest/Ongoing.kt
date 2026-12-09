package com.reprise.app.session.rest

import com.reprise.core.MirrorRow
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.RestTimer
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.firstCurrent
import com.reprise.core.session.liveSetIndex
import com.reprise.core.session.remainingMs
import com.reprise.core.stats.formatClock
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.ceil

enum class RestState { NONE, RUNNING, PAUSED, OVER }

/** What the ongoing session notification says (spec §5.3, frame 25's lower half). */
data class Ongoing(
    val sessionId: String,
    /** The routine's name, or "Workout": the notification's sub-text beside "Reprise". */
    val routine: String,
    /** Epoch ms the session started: the workout clock between rests. */
    val startedAtMs: Long,
    /** "Next: Bench press · set 4 · 82.5 kg × 5"; null once every set is logged. */
    val next: String?,
    /** "Bench press, set 4 · 82.5 kg × 5", the "Rest over" alert's line. */
    val overLine: String?,
    val rest: RestState,
    /** Epoch ms the running rest ends at. */
    val restEndsAtMs: Long?,
    /** Whole seconds a paused rest holds. */
    val pausedLeft: Int?,
)

/** The open session: newest by start, then id, as Today and the PWA's `useStartSession` pick it. */
fun openSession(entries: List<HistoryItem>): HistoryItem? =
    entries
        .filter { it.draft.status == SessionStatus.DRAFT }
        .maxWithOrNull(compareBy<HistoryItem> { it.draft.startedAt ?: it.draft.performedOn }.thenBy { it.id })

private fun MirrorRow.name() = (data["name"] as? JsonPrimitive)?.contentOrNull

private fun load(
    set: ExerciseSet,
    unit: WeightUnit,
) = listOfNotNull(set.weightKg?.let { formatWeight(it, unit) }, set.reps?.toString()).joinToString(" × ")

/**
 * The notification for the open session, or null when none is open. [names] maps catalogue ids to
 * names; the next set is the first one left, as the session screen first focuses it.
 */
fun ongoingFor(
    entries: List<HistoryItem>,
    names: Map<String, String>,
    routines: List<MirrorRow>,
    unit: WeightUnit,
    timer: RestTimer?,
    nowMs: Long,
): Ongoing? {
    val item = openSession(entries) ?: return null
    val draft = item.draft
    val exercise: SessionExercise? = firstCurrent(draft)?.let { id -> draft.exercises.firstOrNull { it.id == id } }
    val set = exercise?.let { e -> liveSetIndex(e)?.let { e.sets[it] } }
    val heading = exercise?.let { it.customName ?: it.exerciseId?.let(names::get) ?: "Exercise" }
    val figure = set?.let { load(it, unit) }.orEmpty()
    val next =
        if (heading != null && set != null) {
            "Next: $heading · set ${set.setIndex + 1}" + figure.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        } else {
            null
        }
    val over =
        if (heading != null && set != null) {
            "$heading, set ${set.setIndex + 1}" + figure.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        } else {
            null
        }
    val mine = timer?.takeIf { it.sessionId == item.id }
    val state =
        when {
            mine == null -> RestState.NONE
            mine.remainingMs != null -> RestState.PAUSED
            remainingMs(mine, nowMs) == 0L -> RestState.OVER
            else -> RestState.RUNNING
        }
    val routine = draft.routineId?.let { id -> routines.firstOrNull { it.id == id }?.name() } ?: "Workout"
    val started =
        (draft.startedAt ?: "${draft.performedOn}T00:00:00Z").let {
            java.time.Instant
                .parse(
                    it,
                ).toEpochMilli()
        }
    return Ongoing(
        sessionId = item.id,
        routine = routine,
        startedAtMs = started,
        next = next,
        overLine = over,
        rest = state,
        restEndsAtMs = mine?.endsAt?.takeIf { state == RestState.RUNNING },
        pausedLeft = mine?.remainingMs?.let { ceil(it / 1000.0).toInt() },
    )
}

/** The notification's title for its rest state. */
fun ongoingTitle(o: Ongoing): String =
    when (o.rest) {
        RestState.NONE -> o.next ?: "Every set is logged"
        RestState.RUNNING -> "Rest"
        RestState.PAUSED -> "Paused · ${formatClock((o.pausedLeft ?: 0).toDouble())} left"
        RestState.OVER -> "Rest is over"
    }
