package com.reprise.app.session.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.MirroredPlace
import com.reprise.core.MirrorRow
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseUsage
import com.reprise.core.exercise.exerciseUsage
import com.reprise.core.session.ExerciseFilter
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.Session
import com.reprise.core.session.SessionCriteria
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.filterSessions
import com.reprise.core.session.formatDuration
import com.reprise.core.session.groupByWeek
import com.reprise.core.session.sessionDurationSeconds
import com.reprise.core.session.sessionTotals
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatTonnage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Instant

private const val NAMES_SHOWN = 3
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.UK)
private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)

private fun plural(
    count: Int,
    word: String,
) = "$count $word${if (count == 1) "" else "s"}"

/** One session in the list: frame 20's row, the PWA's `HistoryRow`. */
data class HistoryRow(
    val id: String,
    val weekday: String,
    val day: String,
    val title: String,
    val open: Boolean,
    /** "Gym · 1 h 05", "Gym · started 07:10"; empty when there is nothing to say. */
    val facts: String,
    /** "Bench press, Row, Pull-up +2"; empty with no exercises. */
    val exercises: String,
    /** Null when the session moved no load. */
    val tonnage: String?,
    val sets: String,
)

data class WeekRow(
    val start: String,
    val label: String,
    val totals: String,
    val rows: List<HistoryRow>,
)

enum class FilterKind { PLACE, ROUTINE, EXERCISE, FROM, TO }

/** An active filter's chip; tapping it applies [clear]. */
data class FilterChipModel(
    val kind: FilterKind,
    val label: String,
    val clear: SessionCriteria,
)

data class HistoryState(
    val unreadable: Int,
    val filtering: Boolean,
    val weeks: List<WeekRow>,
    val chips: List<FilterChipModel>,
    /** How many sessions the filters leave: the sheet's "Show n sessions". */
    val matching: Int,
    /** Active places, and the chosen one if it is archived, so the choice can still be seen. */
    val places: List<Pair<String, String>>,
    val routines: List<Pair<String, String>>,
    val routineLabel: String?,
    val exerciseLabel: String?,
    val catalogue: List<CatalogueExercise>,
    val usage: ExerciseUsage,
    /** The device's day, `YYYY-MM-DD`: the month the date pickers open on. */
    val today: String,
)

private data class Mirror(
    val history: com.reprise.core.session.HistoryView,
    val places: List<MirroredPlace>,
    val routines: List<MirrorRow>,
    val catalogue: List<CatalogueExercise>,
    val unit: WeightUnit,
)

/**
 * History and its filters. Port of the PWA's `SessionsPage` and `SessionFilters`: the criteria live
 * here alone, and every change to them applies at once.
 */
class HistoryViewModel(
    reads: MirrorReads,
    unit: Flow<WeightUnit>,
    private val clock: () -> Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : ViewModel() {
    private val chosen = MutableStateFlow(SessionCriteria())
    val criteria: StateFlow<SessionCriteria> = chosen.asStateFlow()

    private val mirror =
        combine(
            reads.sessions(),
            reads.places(includeArchived = true),
            reads.routines(includeArchived = true),
            reads.exercises(),
            unit,
        ) { history, places, routines, exercises, u -> Mirror(history, places, routines, exercises.items, u) }

    val state: StateFlow<HistoryState?> =
        combine(mirror, chosen) { m, c -> build(m, c) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun filter(next: SessionCriteria) {
        chosen.value = next
    }

    private fun build(
        m: Mirror,
        c: SessionCriteria,
    ): HistoryState {
        val names = m.catalogue.associate { it.id to it.name }
        val placeName = { id: String? -> m.places.firstOrNull { it.id == id }?.name }
        val routineName = { id: String? -> m.routines.firstOrNull { it.id == id }?.name() }
        val entries = filterSessions(m.history.entries, c)
        val today =
            java.time.Instant
                .ofEpochMilli(clock().toEpochMilliseconds())
                .atZone(zone)
                .toLocalDate()
                .toString()
        val weeks =
            groupByWeek(entries, today).map { week ->
                val totals =
                    listOfNotNull(
                        plural(week.sessions, "session"),
                        plural(week.sets, "set"),
                        week.tonnageKg.takeIf { it > 0 }?.let { formatTonnage(it, m.unit) },
                    ).joinToString(" · ")
                WeekRow(
                    week.start,
                    week.label,
                    totals,
                    week.entries.map { row(it, names, placeName, routineName, m.unit) },
                )
            }
        val exerciseLabel =
            when (val e = c.exercise) {
                is ExerciseFilter.Custom -> e.customName
                is ExerciseFilter.Catalogue -> names[e.exerciseId] ?: "Exercise"
                null -> null
            }
        val selected = m.places.firstOrNull { it.id == c.placeId }?.takeIf { it.archived }
        return HistoryState(
            unreadable = m.history.unreadable,
            filtering = c != SessionCriteria(),
            weeks = weeks,
            chips = chips(c, placeName(c.placeId), routineName(c.routineId), exerciseLabel),
            matching = entries.size,
            places =
                m.places.filter { !it.archived }.map { it.id to it.name } +
                    listOfNotNull(selected?.let { it.id to "${it.name} (archived)" }),
            routines = m.routines.map { it.id to it.name().orEmpty() },
            routineLabel = c.routineId?.let { routineName(it) ?: "Routine" },
            exerciseLabel = exerciseLabel,
            catalogue = m.catalogue,
            usage = exerciseUsage(m.history.entries),
            today = today,
        )
    }

    private fun row(
        item: HistoryItem,
        names: Map<String, String>,
        placeName: (String?) -> String?,
        routineName: (String?) -> String?,
        unit: WeightUnit,
    ): HistoryRow {
        val draft = item.draft
        val open = draft.status == SessionStatus.DRAFT
        val totals = sessionTotals(draft)
        val day = LocalDate.parse(draft.performedOn)
        val time =
            if (open) {
                draft.startedAt?.let {
                    "started ${HOUR_MINUTE.format(
                        java.time.Instant
                            .parse(it)
                            .atZone(zone),
                    )}"
                }
            } else {
                formatDuration(sessionDurationSeconds(draft))
            }
        return HistoryRow(
            id = item.id,
            weekday = WEEKDAY.format(day),
            day = "${day.dayOfMonth}",
            title = routineName(draft.routineId) ?: "Session",
            open = open,
            facts = listOfNotNull(placeName(draft.placeId), time).filter { it.isNotEmpty() }.joinToString(" · "),
            exercises = exerciseSummary(draft, names),
            tonnage = totals.tonnageKg.takeIf { it > 0 }?.let { formatTonnage(it, unit) },
            sets = plural(totals.sets, "set"),
        )
    }
}

private fun MirrorRow.name() = data.text("name")

/** "Bench press, Row, Pull-up +2": what the session was, not only when it was. */
private fun exerciseSummary(
    draft: Session,
    names: Map<String, String>,
): String {
    val all = draft.exercises.map { e -> e.exerciseId?.let { names[it] ?: "Exercise" } ?: e.customName ?: "Exercise" }
    val shown = all.take(NAMES_SHOWN).joinToString(", ")
    val rest = all.size - NAMES_SHOWN
    return if (rest > 0) "$shown +$rest" else shown
}

/** The PWA's `chipsFor`: one chip per active filter, in its order. */
private fun chips(
    c: SessionCriteria,
    place: String?,
    routine: String?,
    exercise: String?,
): List<FilterChipModel> =
    listOfNotNull(
        c.placeId?.let { FilterChipModel(FilterKind.PLACE, place ?: "Place", c.copy(placeId = null)) },
        c.routineId?.let { FilterChipModel(FilterKind.ROUTINE, routine ?: "Routine", c.copy(routineId = null)) },
        c.exercise?.let { FilterChipModel(FilterKind.EXERCISE, exercise ?: "Exercise", c.copy(exercise = null)) },
        c.from?.let { FilterChipModel(FilterKind.FROM, "From $it", c.copy(from = null)) },
        c.to?.let { FilterChipModel(FilterKind.TO, "To $it", c.copy(to = null)) },
    )
