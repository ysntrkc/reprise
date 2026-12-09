package com.reprise.app.session.today

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.MirroredPlace
import com.reprise.app.session.data.NAME_ORDER
import com.reprise.app.session.data.uuidV7
import com.reprise.app.session.rest.openSession
import com.reprise.core.MirrorRow
import com.reprise.core.api.model.IncomingShareResponse
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.place.defaultPlaceId
import com.reprise.core.progression.Rule
import com.reprise.core.progression.formatReason
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.HistoryView
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.StartMirrors
import com.reprise.core.session.formatDuration
import com.reprise.core.session.prescriptionsFor
import com.reprise.core.session.previewFrom
import com.reprise.core.session.sessionDurationSeconds
import com.reprise.core.session.sessionTotals
import com.reprise.core.session.startDay
import com.reprise.core.text
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatTonnage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** `useStartSession`'s fallback. */
const val START_FAILED = "Could not start session"
const val ROUTINE_GONE = "This routine is no longer on this device — it may have been deleted elsewhere."

data class LiveCard(
    val id: String,
    val name: String,
    val started: String,
    val line: String,
)

data class RoutineRow(
    val id: String,
    val name: String,
    val line: String,
)

data class LastRow(
    val id: String,
    val name: String,
    val line: String,
    val tonnage: String,
)

data class TodayState(
    val status: String?,
    val unreadable: Int,
    val live: LiveCard?,
    val routines: List<RoutineRow>,
    val last: LastRow?,
    val archivedRoutines: List<RoutineRow>,
    val online: Boolean,
)

/** Which sheet is open: a routine's, or the empty session's. */
sealed interface SheetTarget {
    data class Routine(
        val id: String,
        /** As it was when the sheet opened, so a routine deleted meanwhile is still named. */
        val name: String,
    ) : SheetTarget

    data object Empty : SheetTarget
}

data class PreviewRow(
    val id: String,
    val name: String,
    val target: String,
    /** The prescription's reason, in the web's words; null where no rule applies. */
    val reason: String?,
    val weight: String,
)

data class SheetView(
    val title: String,
    val startLabel: String,
    val placeId: String?,
    val placeLabel: String,
    /** Null is "No place", offered only where the routine itself names none. */
    val placeOptions: List<Pair<String?, String>>,
    val summary: String?,
    /** Consecutive superset members share a group; anything else stands alone. */
    val groups: List<List<PreviewRow>>,
    val missing: Boolean,
    val routineId: String?,
)

/** The open session the guard asks about. */
data class Guard(
    val id: String,
    val title: String,
    val body: String,
    val resumeLabel: String,
)

private data class Mirror(
    val history: HistoryView,
    val routines: List<MirrorRow>,
    val places: List<MirroredPlace>,
    val exercises: List<CatalogueExercise>,
    val start: StartMirrors,
)

internal fun MirrorRow.text(key: String) = data.text(key)

private fun MirrorRow.archived() = (data[ARCHIVED] as? JsonPrimitive)?.content == "true"

private const val ARCHIVED = "archived"

/**
 * Today, the start sheet and the guard. Port of the PWA's `RoutinesPage`, `StartSheet` and
 * `useStartSession`: the sheet composes without saving; Start composes again at the tap's instant and
 * saves, asking first when another session is still open.
 */
class TodayViewModel(
    reads: MirrorReads,
    unit: Flow<WeightUnit>,
    waiting: Flow<Int>,
    private val online: Flow<Boolean>,
    /** [com.reprise.app.session.data.SessionWrites.create]. */
    private val create: suspend (Session, Instant) -> String,
    private val clock: () -> Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val mintId: () -> String = ::uuidV7,
    private val listIncoming: suspend () -> List<IncomingShareResponse> = { emptyList() },
) : ViewModel() {
    private val mirror: StateFlow<Mirror?> =
        combine(
            reads.sessions(),
            reads.routines(includeArchived = true),
            reads.places(includeArchived = true),
            reads.exercises(),
            reads.startMirrors(unit),
        ) { history, routines, places, exercises, start ->
            Mirror(history, routines, places, exercises.items, start)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun today() =
        java.time.Instant
            .ofEpochMilli(clock().toEpochMilliseconds())
            .atZone(zone)
            .toLocalDate()

    private fun localStartDay(instant: Instant): String =
        startDay(instant.toString(), zone.rules.getOffset(instant.toJavaInstant()).totalSeconds / 60)

    val state: StateFlow<TodayState?> =
        combine(mirror, waiting, online) { m, count, isOnline ->
            m?.let { today(it, statusLine(isOnline, count), isOnline) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val incomingShares = MutableStateFlow<List<IncomingShareResponse>>(emptyList())
    private val incomingRefresh = MutableStateFlow(0)
    val incoming: StateFlow<List<IncomingShareResponse>> = incomingShares

    fun removeIncomingShare(id: String) {
        incomingShares.update { shares -> shares.filterNot { it.id == id } }
        incomingRefresh.update { it + 1 }
    }

    /** Fetch while Train is visible, including on reconnect and after an inbox response. */
    suspend fun observeIncoming() {
        val refreshes = combine(online.distinctUntilChanged(), incomingRefresh) { connected, _ -> connected }
        try {
            refreshes.collectLatest { connected ->
                if (connected) {
                    try {
                        incomingShares.value = listIncoming().filter { !it.id.isNullOrBlank() }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // Keep the visible inbox when a refresh fails.
                    }
                } else {
                    incomingShares.value = emptyList()
                }
            }
        } finally {
            incomingShares.value = emptyList()
        }
    }

    private val target = MutableStateFlow<SheetTarget?>(null)

    /** A place the user picked on the sheet; null is "No place". */
    private data class Choice(
        val placeId: String?,
    )

    // Unset until the user picks one: the routine's own place, or the usual one for an empty session.
    private val chosenPlace = MutableStateFlow<Choice?>(null)

    val sheet: StateFlow<SheetView?> =
        combine(target, chosenPlace, mirror) { t, chosen, m ->
            if (t == null || m == null) null else sheetOf(t, chosen, m)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var guard by mutableStateOf<Guard?>(null)
        private set

    private fun placeName(
        m: Mirror,
        id: String?,
    ) = m.places.firstOrNull { it.id == id }?.name ?: "No place"

    private fun routineName(
        m: Mirror,
        id: String?,
    ) = m.routines.firstOrNull { it.id == id }?.text("name") ?: "Session"

    private fun today(
        m: Mirror,
        status: String?,
        online: Boolean,
    ): TodayState {
        val today = today()
        val entries = m.history.entries
        val live = openSession(m.history.entries)
        val last =
            entries
                .filter { it.draft.status == SessionStatus.COMPLETED }
                .maxWithOrNull(compareBy<HistoryItem> { it.draft.completedAt ?: it.draft.performedOn }.thenBy { it.id })
        val latest = mutableMapOf<String, String>()
        entries.forEach { (_, _, draft) ->
            val id = draft.routineId ?: return@forEach
            if (draft.performedOn > (latest[id] ?: "")) latest[id] = draft.performedOn
        }
        val (routines, archived) = m.routines.partition { !it.archived() }

        fun rows(items: List<MirrorRow>) =
            items
                .sortedWith(
                    compareBy<MirrorRow> { latest[it.id] ?: "" }.thenBy(NAME_ORDER) { it.text("name").orEmpty() },
                ).map { row ->
                    val count = counted(row.data.exerciseCount(), "exercise", "exercises")
                    val day = latest[row.id]
                    val done = day?.let { "last ${relativeDay(it, today)}" } ?: "never done"
                    RoutineRow(
                        row.id,
                        row.text("name").orEmpty(),
                        "$count · ${placeName(m, row.text("placeId"))} · $done",
                    )
                }
        return TodayState(
            status = status,
            unreadable = m.history.unreadable,
            live = live?.let { liveCard(m, it) },
            routines = rows(routines),
            archivedRoutines = rows(archived),
            online = online,
            last =
                last?.let { (id, _, draft) ->
                    val duration = formatDuration(sessionDurationSeconds(draft)) ?: "—"
                    LastRow(
                        id,
                        routineName(m, draft.routineId),
                        "${formatDay(draft.performedOn)} · ${placeName(m, draft.placeId)} · $duration",
                        formatTonnage(sessionTotals(draft).tonnageKg, m.start.unit),
                    )
                },
        )
    }

    private fun liveCard(
        m: Mirror,
        item: HistoryItem,
    ): LiveCard {
        val draft = item.draft
        val total = draft.exercises.size
        val done = draft.exercises.count { exercise -> exercise.sets.any { it.completed } }
        val sets = counted(sessionTotals(draft).sets, "set", "sets")
        return LiveCard(
            item.id,
            routineName(m, draft.routineId),
            startedLine(draft.startedAt, zone),
            "${placeName(m, draft.placeId)} · $done of ${counted(total, "exercise", "exercises")} · $sets logged",
        )
    }

    private fun usualPlace(m: Mirror) = defaultPlaceId(m.places.map { it.place }, m.history.entries.map { it.draft })

    private fun placeFor(
        t: SheetTarget,
        chosen: Choice?,
        m: Mirror,
    ): String? =
        if (chosen != null) {
            chosen.placeId
        } else {
            when (t) {
                SheetTarget.Empty -> usualPlace(m)
                is SheetTarget.Routine -> m.routines.firstOrNull { it.id == t.id }?.text("placeId")
            }
        }

    private fun sheetOf(
        t: SheetTarget,
        chosen: Choice?,
        m: Mirror,
    ): SheetView {
        val routine = (t as? SheetTarget.Routine)?.let { r -> m.routines.firstOrNull { it.id == r.id } }
        val placeId = placeFor(t, chosen, m)
        val name = routine?.text("name") ?: (t as? SheetTarget.Routine)?.name
        // A routine that names a place keeps one; anything else may have none.
        val allowEmpty = routine?.text("placeId") == null
        val active = m.places.filter { !it.archived || it.id == placeId }
        val options =
            (if (allowEmpty) listOf<Pair<String?, String>>(null to "No place") else emptyList()) +
                active.map { it.id to if (it.archived) "${it.name} (archived)" else it.name }
        val preview = routine?.let { preview(it, placeId, m) }
        return SheetView(
            title = name ?: "Empty session",
            startLabel = "Start ${name ?: "session"}",
            placeId = placeId,
            placeLabel = placeName(m, placeId),
            placeOptions = options,
            summary = preview?.first,
            groups = preview?.second.orEmpty(),
            missing = t is SheetTarget.Routine && routine == null,
            routineId = routine?.id,
        )
    }

    private fun preview(
        routine: MirrorRow,
        placeId: String?,
        m: Mirror,
    ): Pair<String, List<List<PreviewRow>>> {
        val performedOn = localStartDay(clock())
        val draft = previewFrom(routine, placeId, performedOn, m.start, mintId)
        val prescriptions = prescriptionsFor(routine, placeId, performedOn, m.start)
        val rows =
            draft.exercises.map { exercise ->
                val prescription = exercise.exerciseId?.let { prescriptions[it] }?.takeIf { it.rule != Rule.NONE }
                PreviewRow(
                    exercise.id,
                    exerciseName(exercise, m),
                    previewTarget(exercise),
                    prescription?.let { formatReason(it.reason, m.start.unit) },
                    previewWeight(exercise, m.start.unit),
                ) to exercise.supersetGroup
            }
        val groups = mutableListOf<MutableList<Pair<PreviewRow, String?>>>()
        rows.forEach { row ->
            val previous = groups.lastOrNull()
            if (previous != null && row.second != null && previous.first().second == row.second) {
                previous.add(row)
            } else {
                groups.add(mutableListOf(row))
            }
        }
        val latest =
            m.history.entries
                .filter { it.draft.routineId == routine.id }
                .maxOfOrNull { it.draft.performedOn }
        val summary =
            listOf(
                counted(draft.exercises.size, "exercise", "exercises"),
                counted(draft.exercises.sumOf { it.sets.size }, "set", "sets"),
                latest?.let { "last ${relativeDay(it, today())}" } ?: "never done",
            ).joinToString(" · ")
        return summary to groups.map { group -> group.map { it.first } }
    }

    private fun exerciseName(
        exercise: SessionExercise,
        m: Mirror,
    ) = exercise.customName ?: m.exercises.firstOrNull { it.id == exercise.exerciseId }?.name ?: "Exercise"

    fun openRoutine(id: String) =
        open(
            SheetTarget.Routine(
                id,
                mirror.value
                    ?.routines
                    ?.firstOrNull { it.id == id }
                    ?.text("name")
                    .orEmpty(),
            ),
        )

    fun openEmpty() = open(SheetTarget.Empty)

    private fun open(t: SheetTarget) {
        chosenPlace.value = null
        error = null
        target.value = t
    }

    fun closeSheet() {
        if (!busy) target.value = null
    }

    fun choosePlace(id: String?) {
        chosenPlace.value = Choice(id)
    }

    /** Start, unless another session is open: then [guard] asks first. */
    fun start(onOpen: (String) -> Unit) {
        if (busy || guard != null) return
        val m = mirror.value ?: return
        val t = target.value ?: return
        val open = openSession(m.history.entries)
        if (open == null) {
            write(onOpen)
            return
        }
        val name = routineName(m, open.draft.routineId)
        val startName = (t as? SheetTarget.Routine)?.let { r -> m.routines.firstOrNull { it.id == r.id }?.text("name") }
        guard = Guard(open.id, "$name is still open", guardBody(open.draft, startName, today(), zone), "Resume $name")
    }

    fun resumeOpen(onOpen: (String) -> Unit) {
        val id = guard?.id ?: return
        guard = null
        target.value = null
        onOpen(id)
    }

    fun startAnyway(onOpen: (String) -> Unit) {
        if (guard == null) return
        guard = null
        write(onOpen)
    }

    fun cancelGuard() {
        guard = null
    }

    private fun write(onOpen: (String) -> Unit) {
        val t = target.value ?: return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                val id = create(draftFor(t), clock())
                target.value = null
                onOpen(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                error = caught.message ?: START_FAILED
            } finally {
                busy = false
            }
        }
    }

    /** Composed again at the tap's instant: the preview's day may have passed while the sheet was open. */
    private fun draftFor(t: SheetTarget): Session {
        val m = checkNotNull(mirror.value)
        val now = clock()
        val stamp = now.toString()
        val performedOn = localStartDay(now)
        val placeId = placeFor(t, chosenPlace.value, m)
        return when (t) {
            SheetTarget.Empty -> {
                Session(
                    performedOn = performedOn,
                    placeId = placeId,
                    status = SessionStatus.DRAFT,
                    startedAt = stamp,
                )
            }

            is SheetTarget.Routine -> {
                val routine = m.routines.firstOrNull { it.id == t.id } ?: throw IllegalStateException(ROUTINE_GONE)
                previewFrom(routine, placeId, performedOn, m.start, mintId).copy(startedAt = stamp)
            }
        }
    }
}

private fun JsonObject.exerciseCount() = (this["exercises"] as? JsonArray)?.size ?: 0
