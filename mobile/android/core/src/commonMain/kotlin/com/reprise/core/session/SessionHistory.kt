package com.reprise.core.session

import com.reprise.core.MirrorRow
import com.reprise.core.epochDayOf
import com.reprise.core.isoDay
import com.reprise.core.jsRound
import com.reprise.core.parseMillis
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/*
 * The history list: every mirrored session parsed, filtered, grouped by week and totalled. Port of
 * `web/src/features/session/history.ts`.
 */

/** One mirrored session; [id] and [version] come from the row, which is what the mirror keeps. */
@Serializable
data class HistoryItem(
    val id: String,
    val version: Int,
    val draft: Session,
)

@Serializable
@JsonClassDiscriminator("kind")
sealed interface ExerciseFilter {
    @Serializable
    @SerialName("catalogue")
    data class Catalogue(
        val exerciseId: String,
    ) : ExerciseFilter

    @Serializable
    @SerialName("custom")
    data class Custom(
        val customName: String,
    ) : ExerciseFilter
}

/** Named as the server's `SessionSearchCriteria`. A null criterion is "not filtering on this". */
@Serializable
data class SessionCriteria(
    /** Inclusive `YYYY-MM-DD`. */
    val from: String? = null,
    /** Inclusive `YYYY-MM-DD`. */
    val to: String? = null,
    val placeId: String? = null,
    val routineId: String? = null,
    val exercise: ExerciseFilter? = null,
)

private fun matches(
    draft: Session,
    filter: ExerciseFilter,
) = draft.exercises.any { entry ->
    when (filter) {
        is ExerciseFilter.Catalogue -> {
            entry.exerciseId == filter.exerciseId
        }

        is ExerciseFilter.Custom -> {
            entry.customName != null &&
                entry.customName.lowercase() == filter.customName.lowercase()
        }
    }
}

/** Every populated criterion must hold. Dates compare as ISO strings; both bounds are inclusive. */
fun filterSessions(
    entries: List<HistoryItem>,
    criteria: SessionCriteria,
): List<HistoryItem> =
    entries.filter { (_, _, draft) ->
        (criteria.from == null || draft.performedOn >= criteria.from) &&
            (criteria.to == null || draft.performedOn <= criteria.to) &&
            (criteria.placeId == null || draft.placeId == criteria.placeId) &&
            (criteria.routineId == null || draft.routineId == criteria.routineId) &&
            (criteria.exercise == null || matches(draft, criteria.exercise))
    }

/** [unreadable] rows are counted and shown, never quietly dropped. */
@Serializable
data class HistoryView(
    val entries: List<HistoryItem>,
    val unreadable: Int,
)

/** Every mirrored row, parsed; newest first (date, then id), any draft pinned above. */
fun toHistory(rows: List<MirrorRow>): HistoryView {
    val parsed = rows.map { row -> parseMirroredSession(row.data)?.let { HistoryItem(row.id, row.version, it) } }
    val entries =
        parsed.filterNotNull().sortedWith(
            compareByDescending<HistoryItem> { it.draft.status == SessionStatus.DRAFT }
                .thenByDescending { it.draft.performedOn }
                .thenByDescending { it.id },
        )
    return HistoryView(entries, parsed.count { it == null })
}

@Serializable
data class SessionTotals(
    val sets: Int,
    val tonnageKg: Double,
)

/** Logged non-warm-up sets and their total external strength load, including weighted bodyweight work. */
fun sessionTotals(draft: Session): SessionTotals {
    var sets = 0
    var tonnageKg = 0.0
    for (exercise in draft.exercises) {
        for (set in exercise.sets) {
            if (!set.completed || set.setType == SetType.WARMUP) continue
            sets += 1
            val weight = set.weightKg ?: 0.0
            val reps = set.reps ?: 0
            if (exercise.kind == LoggingKind.STRENGTH && weight > 0 && reps > 0) {
                tonnageKg += weight * reps * (if (set.perSide) 2 else 1)
            }
        }
    }
    return SessionTotals(sets, tonnageKg)
}

@Serializable
data class WeekGroup(
    /** Monday of the week, `YYYY-MM-DD`. */
    val start: String,
    val label: String,
    /** "5–11 Oct"; empty when the label already is the range. */
    val range: String,
    val entries: List<HistoryItem>,
    val sessions: Int,
    val sets: Int,
    val tonnageKg: Double,
)

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Monday of the week holding [iso]; 1970-01-01 was a Thursday. */
private fun mondayOf(iso: String): Long {
    val day = epochDayOf(iso) ?: error("Not a day: $iso")
    return day - (day + 3).mod(7L)
}

private fun rangeLabel(monday: Long): String {
    val start = isoDay(monday)
    val end = isoDay(monday + 6)
    val (startMonth, startDay) = start.substring(5, 7).toInt() to start.substring(8).toInt()
    val (endMonth, endDay) = end.substring(5, 7).toInt() to end.substring(8).toInt()
    val from = if (startMonth == endMonth) "$startDay" else "$startDay ${MONTHS[startMonth - 1]}"
    return "$from–$endDay ${MONTHS[endMonth - 1]}"
}

/**
 * Monday-first weeks, newest first; inside a week the entries keep their order (a draft stays first).
 * [today] is the device's local date.
 */
fun groupByWeek(
    entries: List<HistoryItem>,
    today: String,
): List<WeekGroup> {
    val thisMonday = mondayOf(today)
    val byWeek = linkedMapOf<Long, MutableList<HistoryItem>>()
    entries.forEach { byWeek.getOrPut(mondayOf(it.draft.performedOn)) { mutableListOf() } += it }
    return byWeek.entries.sortedByDescending { it.key }.map { (monday, week) ->
        val range = rangeLabel(monday)
        val named =
            when (monday) {
                thisMonday -> "This week"
                thisMonday - 7 -> "Last week"
                else -> null
            }
        val totals = week.map { sessionTotals(it.draft) }
        WeekGroup(
            isoDay(monday),
            named ?: range,
            if (named ==
                null
            ) {
                ""
            } else {
                range
            },
            week,
            week.size,
            totals.sumOf { it.sets },
            totals.sumOf { it.tonnageKg },
        )
    }
}

/** "58 min", "1 h 04"; null when the duration is unknown. */
fun formatDuration(seconds: Int?): String? {
    if (seconds == null) return null
    val minutes = jsRound(seconds / 60.0).toInt()
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}"
}

/** The stored duration, else the span between the stamps the client wrote; null when unknown or not positive. */
fun sessionDurationSeconds(draft: Session): Int? {
    draft.durationSeconds?.let { return it }
    val started = draft.startedAt ?: return null
    val completed = draft.completedAt ?: return null
    val seconds = jsRound((parseMillis(completed) - parseMillis(started)) / 1000)
    return if (seconds > 0) seconds.toInt() else null
}
