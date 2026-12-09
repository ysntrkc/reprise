package com.reprise.app.session.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.MirroredPlace
import com.reprise.app.session.data.canReopen
import com.reprise.app.session.data.uuidV7
import com.reprise.app.settings.Preferences
import com.reprise.core.MirrorRow
import com.reprise.core.equipment.ExerciseKey
import com.reprise.core.equipment.Observed
import com.reprise.core.equipment.RackEntry
import com.reprise.core.equipment.ambiguousKind
import com.reprise.core.equipment.baseOf
import com.reprise.core.equipment.observeLadder
import com.reprise.core.equipment.selectEntry
import com.reprise.core.equipment.storableKgIn
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseUsage
import com.reprise.core.exercise.exerciseUsage
import com.reprise.core.exercise.lastTimeFor
import com.reprise.core.progression.StepInput
import com.reprise.core.progression.StepPlace
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.ExerciseSet
import com.reprise.core.session.HistoryItem
import com.reprise.core.session.HoldTimer
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.RECORD_ORDER
import com.reprise.core.session.RecordBest
import com.reprise.core.session.RestDefaults
import com.reprise.core.session.RestKind
import com.reprise.core.session.RestTimer
import com.reprise.core.session.Session
import com.reprise.core.session.SessionExercise
import com.reprise.core.session.SessionStatus
import com.reprise.core.session.SessionSummary
import com.reprise.core.session.SetType
import com.reprise.core.session.StartMirrors
import com.reprise.core.session.WarmupRung
import com.reprise.core.session.addExercise
import com.reprise.core.session.adjust
import com.reprise.core.session.afterLog
import com.reprise.core.session.elapsedSeconds
import com.reprise.core.session.exerciseSets
import com.reprise.core.session.firstCurrent
import com.reprise.core.session.groupAdjacent
import com.reprise.core.session.liveSetIndex
import com.reprise.core.session.moveBlock
import com.reprise.core.session.nextSet
import com.reprise.core.session.pause
import com.reprise.core.session.poolFor
import com.reprise.core.session.recordsForSet
import com.reprise.core.session.restFor
import com.reprise.core.session.resume
import com.reprise.core.session.summarise
import com.reprise.core.session.swapExercise
import com.reprise.core.session.warmupRungs
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.formatWeight
import com.reprise.core.units.formatWeightError
import com.reprise.core.units.fromDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.max
import kotlin.time.Instant
import com.reprise.core.session.addWarmups as withWarmups
import com.reprise.core.session.removeExercise as withoutExercise
import com.reprise.core.session.removeSet as withoutSet

const val ALL_LOGGED = "Every set is logged. Complete the session when ready."
const val SAVE_FAILED = "Could not save"
const val UNDO_CHANGED = "This session changed since; undo is no longer available."

/** The server's cap on sets in one exercise. */
private const val MAX_SETS = 100

enum class SessionView { FOCUS, LIST }

/** What Undo puts back: the draft before a removal, at the version it was made from. */
data class Undo(
    val draft: Session,
    val current: String?,
    val label: String,
    val version: Int,
)

/** Frame 18's line after a log: the set, its exercise's name, and the record it set. */
data class RecordNote(
    val setId: String,
    val name: String,
    val best: RecordBest,
)

/** A place the session can be moved to; an archived one is offered only while it is the session's own. */
data class PlaceOption(
    val id: String,
    val label: String,
)

/** The footer's one action, as `SessionPage`'s `footerAction` decides it. */
sealed interface Primary {
    /** Frame 18: every set is logged and the list is up. */
    data object Complete : Primary

    data class LogSet(
        val label: String,
        val setId: String,
    ) : Primary

    data class StartHold(
        val label: String,
        val setId: String,
    ) : Primary

    /** The label counts up from [startedAt]: "Stop at 0:42". */
    data class StopHold(
        val setId: String,
        val startedAt: Long,
    ) : Primary

    /** To [exerciseId], or to the list when there is none. */
    data class Next(
        val label: String,
        val exerciseId: String?,
    ) : Primary

    data class Back(
        val label: String,
        val exerciseId: String,
    ) : Primary
}

/** Everything Focus draws for the current exercise. */
data class FocusModel(
    val exercise: SessionExercise,
    val heading: String,
    val eyebrow: String?,
    val reason: String?,
    val lastTime: String?,
    val superset: String?,
    val equipment: String?,
    val rack: RackEntry?,
    /** Two entries of one kind here: no bar or plates drawn from a guess. */
    val rackOff: Boolean,
    val liveIndex: Int?,
    /** The hold running on the live set, if any. */
    val hold: HoldTimer?,
    /** What was lifted here before: the weight sheet's chips. */
    val observed: Observed?,
    val observedPerHand: Observed?,
    val placeName: String?,
    /** Null unless Add warm-ups is on offer (the PWA's `canWarmup`). */
    val warmups: Warmups?,
)

data class SessionModel(
    val status: SessionStatus,
    val readOnly: Boolean,
    val startedAt: String?,
    val exercises: List<SessionExercise>,
    val headings: List<String>,
    val done: List<Boolean>,
    val currentIndex: Int,
    val focus: FocusModel?,
    val primary: Primary?,
    val unit: WeightUnit,
    val effort: Boolean,
    /** Weights hidden for this session on the weight sheet. */
    val hidden: List<Double>,
    /** This session's rest, running, paused or over; null when none. */
    val rest: RestTimer?,
    /** "Bench press · set 4"; null once every set is logged. */
    val next: String?,
    /** "82.5 kg × 5", the next set's load for the rest screen. */
    val nextLoad: String?,
    val nextSetNumber: Int?,
    /** The routine's name, else "Workout". */
    val title: String,
    val performedOn: String,
    val placeId: String?,
    val placeName: String?,
    val placeOptions: List<PlaceOption>,
    val sessionNote: String?,
    val fromRoutine: Boolean,
    val catalogue: Map<String, CatalogueExercise>,
    val usage: ExerciseUsage,
    /** Each logged set's best record this session, by set id: the card tag and the ledger badge. */
    val records: Map<String, RecordBest>,
    /** Frame 19's summary; null until the session is completed. */
    val summary: SessionSummary?,
    val completedAt: String?,
    /** Reopen is offered (BR-03's 48 hours, judged when the model was built). */
    val canReopen: Boolean,
    val draft: Session,
    val routineForUpdate: MirrorRow?,
)

private data class Sources(
    val item: HistoryItem?,
    val others: List<HistoryItem>,
    val names: Map<String, Pair<String, String?>>,
    val catalogue: Map<String, CatalogueExercise>,
    val usage: ExerciseUsage,
    val places: Map<String, MirroredPlace>,
    val routines: List<MirrorRow>,
    val mirrors: StartMirrors,
)

private data class Settings(
    val effort: Boolean,
    val defaults: RestDefaults,
    val hold: HoldTimer?,
    val hidden: List<Double>,
    val rest: RestTimer?,
)

/**
 * One session's state and its logging path. Port of the PWA's `SessionPage`: every edit starts from
 * the newest draft handed to a write, writes run one after another, and a mirror emission is the
 * truth again once nothing is in flight.
 */
class SessionViewModel(
    val id: String,
    reads: MirrorReads,
    private val prefs: Preferences,
    /** [com.reprise.app.session.data.SessionWrites.update]. */
    private val update: suspend (String, Session, Instant, Int) -> Unit,
    /** [com.reprise.app.session.data.SessionWrites.complete]. */
    private val complete: suspend (String, Instant, Int, Int?) -> Unit,
    /** [com.reprise.app.session.data.SessionWrites.delete]. */
    private val delete: suspend (String, Instant) -> Unit,
    /** [com.reprise.app.session.data.SessionWrites.reopen]. */
    private val reopen: suspend (String, Instant, Int) -> Unit,
    private val clock: () -> Instant,
    private val mintId: () -> String = ::uuidV7,
) : ViewModel() {
    var view by mutableStateOf(SessionView.FOCUS)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var missing by mutableStateOf(false)
        private set
    var defaults by mutableStateOf<RestDefaults?>(null)
        private set
    var undo by mutableStateOf<Undo?>(null)
        private set
    var record by mutableStateOf<RecordNote?>(null)
        private set

    private val current = MutableStateFlow<String?>(null)

    // [view] is Compose state for the screen; this copy lets the model re-derive when it changes.
    private val viewFlow = MutableStateFlow(SessionView.FOCUS)
    private val writeQueue = Mutex()
    private var latest: Session? = null
    private var pending = 0
    private var row: HistoryItem? = null

    /** Every other session here: the history records are judged against. */
    private var earlier: List<Session> = emptyList()

    private val sources =
        combine(
            reads.sessions(),
            reads.exercises(),
            reads.places(includeArchived = true),
            reads.routines(includeArchived = true),
            reads.startMirrors(prefs.unit),
        ) { history, exercises, places, routines, mirrors ->
            val item = history.entries.firstOrNull { it.id == id }
            Sources(
                item,
                history.entries.filter { it.id != id },
                exercises.items.associate { it.id to (it.name to it.equipment) },
                exercises.items.associateBy { it.id },
                exerciseUsage(history.entries),
                places.associateBy { it.id },
                routines,
                mirrors,
            )
        }

    private val settings =
        combine(
            prefs.effort,
            prefs.restDefaults,
            prefs.holdTimer,
            prefs.missingToday(id),
            prefs.restTimer,
        ) { effort, rest, hold, hidden, timer ->
            // A rest left running in another session is not this one's.
            Settings(effort, rest, hold, hidden, timer?.takeIf { it.sessionId == id })
        }

    val model: StateFlow<SessionModel?> =
        combine(sources, settings, current, viewFlow) { s, set, chosen, shown ->
            row = s.item
            earlier = s.others.map { it.draft }
            // Once the row has caught up (or changed under us, e.g. a pull), it is the truth again.
            if (pending == 0) latest = null
            // A pull moved the row on: putting the old draft back would undo someone else's change.
            undo?.takeIf { s.item?.version != it.version }?.let {
                undo = null
                note = UNDO_CHANGED
            }
            defaults = set.defaults
            missing = s.item == null
            s.item?.let { build(it, s, set, chosen, shown) }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private fun showView(next: SessionView) {
        view = next
        viewFlow.value = next
    }

    private fun heading(
        e: SessionExercise,
        s: Sources,
    ) = e.customName ?: e.exerciseId?.let { s.names[it]?.first } ?: "Exercise"

    private fun build(
        item: HistoryItem,
        s: Sources,
        set: Settings,
        chosen: String?,
        shown: SessionView,
    ): SessionModel {
        val draft = item.draft
        val readOnly = draft.status == SessionStatus.COMPLETED
        val ordered = draft.exercises.sortedBy { it.orderIndex }
        val currentId = chosen?.takeIf { c -> ordered.any { it.id == c } } ?: firstCurrent(draft)
        val index = ordered.indexOfFirst { it.id == currentId }
        val exercise = ordered.getOrNull(index)
        val headings = ordered.map { heading(it, s) }
        val list = readOnly || shown == SessionView.LIST || exercise == null
        val focus = exercise?.let { focusOf(it, item, s, set) }
        val live = exercise?.let { e -> liveSetIndex(e)?.let { e.sets[it] } }
        val routine = draft.routineId?.let { r -> s.routines.firstOrNull { it.id == r } }
        val place = draft.placeId?.let { s.places[it] }
        return SessionModel(
            status = draft.status,
            readOnly = readOnly,
            startedAt = draft.startedAt,
            exercises = ordered,
            headings = headings,
            done = ordered.map { e -> e.sets.isNotEmpty() && e.sets.all { it.completed } },
            currentIndex = index,
            focus = focus,
            primary = if (readOnly || exercise == null) null else primaryOf(draft, ordered, index, list, focus!!, s),
            unit = s.mirrors.unit,
            effort = set.effort,
            hidden = set.hidden,
            rest = set.rest,
            next = nextOf(draft, exercise, live, s),
            nextLoad = live?.let { loadOf(it, s.mirrors.unit) },
            nextSetNumber = live?.setIndex?.plus(1),
            title = routine?.let { (it.data["name"] as? JsonPrimitive)?.contentOrNull } ?: "Workout",
            performedOn = draft.performedOn,
            placeId = draft.placeId,
            placeName = place?.name,
            placeOptions =
                s.places.values
                    .filter {
                        !it.archived || it.id == draft.placeId
                    }.map { PlaceOption(it.id, labelOf(it)) },
            sessionNote = draft.note,
            fromRoutine = draft.routineId != null,
            catalogue = s.catalogue,
            usage = s.usage,
            records = recordsOf(draft),
            summary = if (readOnly) summarise(draft, earlier, s.mirrors.unit) else null,
            completedAt = draft.completedAt,
            canReopen = readOnly && canReopen(draft.completedAt, clock()),
            draft = draft,
            routineForUpdate = routine?.takeIf { readOnly && (it.data["name"] as? JsonPrimitive)?.isString == true },
        )
    }

    private fun labelOf(place: MirroredPlace) = if (place.archived) "${place.name} (archived)" else place.name

    private fun focusOf(
        e: SessionExercise,
        item: HistoryItem,
        s: Sources,
        set: Settings,
    ): FocusModel {
        val draft = item.draft
        val group = groupAdjacent(draft.exercises).firstOrNull { g -> g.exercises.any { it.id == e.id } }
        val superset =
            group?.exercises?.takeIf { it.size > 1 }?.let { members ->
                supersetLine(members.indexOfFirst { it.id == e.id }, members.size, heading(members.last(), s))
            }
        val equipment = e.exerciseId?.let { s.names[it]?.second }
        val place = draft.placeId?.let { s.places[it] }
        // Only a described place has a rack; an inferred one is history alone.
        val entries = place?.takeIf { it.described }?.equipment.orEmpty()
        val rack = selectEntry(entries, equipment)
        val live = liveSetIndex(e)
        val liveId = live?.let { e.sets[it].id }
        val routine = draft.routineId?.let { r -> s.routines.firstOrNull { it.id == r } }
        val sessions = s.mirrors.sessions.map { it.data }
        val key = keyOf(e)
        return FocusModel(
            exercise = e,
            heading = heading(e, s),
            eyebrow = prescriptionLine(e, set.defaults),
            reason = reasonText(reasonFor(item.id, draft, e, routine, s.mirrors), s.mirrors.unit),
            lastTime = e.exerciseId?.let { lastTimeLine(lastTimeFor(s.others, it), s.mirrors.unit) },
            superset = superset,
            equipment = equipment,
            rack = rack,
            rackOff = ambiguousKind(entries, equipment) != null,
            liveIndex = live,
            // A timer for a set that is not open here belongs to nothing on this screen.
            hold = set.hold?.takeIf { e.kind == LoggingKind.HOLD && it.setId == liveId },
            observed = draft.placeId?.let { observeLadder(sessions, it, key) },
            observedPerHand =
                draft.placeId?.takeIf { equipment == "dumbbell" }?.let {
                    observeLadder(sessions, it, key, perHand = true)
                },
            placeName = place?.name,
            warmups = warmupsFor(e, draft, equipment, rack, place, s.mirrors),
        )
    }

    /** Port of `SessionPage`'s `next`: with every set logged there is nothing to name. */
    private fun nextOf(
        draft: Session,
        exercise: SessionExercise?,
        live: ExerciseSet?,
        s: Sources,
    ): String? {
        // A live set anywhere puts an exercise in focus, so the PWA's "Workout" fallback never shows here.
        if (exercise == null || draft.exercises.none { liveSetIndex(it) != null }) return null
        return heading(exercise, s) + live?.let { " · set ${it.setIndex + 1}" }.orEmpty()
    }

    private fun loadOf(
        set: ExerciseSet,
        unit: WeightUnit,
    ): String? {
        val parts = listOfNotNull(set.weightKg?.let { formatWeight(it, unit) }, set.reps?.toString())
        return parts.joinToString(" × ").ifEmpty { null }
    }

    private fun keyOf(e: SessionExercise): ExerciseKey =
        e.exerciseId?.let { ExerciseKey.ById(it) } ?: ExerciseKey.ByName(e.customName.orEmpty())

    /** Port of `FocusExercise`'s `canWarmup` and the rungs it offers. */
    private fun warmupsFor(
        e: SessionExercise,
        draft: Session,
        equipment: String?,
        rack: RackEntry?,
        place: MirroredPlace?,
        mirrors: StartMirrors,
    ): Warmups? {
        val bodyweightGear = equipment == "body only" || equipment == "bodyweight"
        if (e.kind != LoggingKind.STRENGTH || e.bodyweight || bodyweightGear) return null
        if (e.sets.any { it.completed || it.setType == SetType.WARMUP }) return null
        val workingKg = e.sets.firstOrNull { it.setType != SetType.WARMUP }?.weightKg ?: 0.0
        val barKg =
            when {
                equipment != "barbell" -> null
                rack?.kind == "BARBELL" && baseOf(rack) > 0 -> storableKgIn(baseOf(rack), rack.unit)
                else -> fromDisplay(if (mirrors.unit == WeightUnit.LB) 45.0 else 20.0, mirrors.unit)
            }
        val stepPlace = draft.placeId?.let { StepPlace(it, place?.name ?: "this place", rack?.let(::listOf)) }
        val input =
            StepInput(
                baseKg = workingKg,
                bodyweight = e.bodyweight,
                perSide = e.sets.firstOrNull()?.perSide ?: false,
                equipment = equipment,
                unit = mirrors.unit,
                place = stepPlace,
                exerciseId = e.exerciseId.orEmpty(),
                sessions = mirrors.sessions,
            )
        val rungs = warmupRungs(workingKg, barKg, input)
        val room = MAX_SETS - e.sets.size
        return Warmups(rungs, workingKg, room).takeIf { rungs.isNotEmpty() && rungs.size <= room }
    }

    private fun primaryOf(
        draft: Session,
        ordered: List<SessionExercise>,
        index: Int,
        list: Boolean,
        focus: FocusModel,
        s: Sources,
    ): Primary {
        val e = focus.exercise
        val live = focus.liveIndex?.let { e.sets[it] }
        if (list) {
            if (ordered.all { x -> x.sets.isNotEmpty() && x.sets.all { it.completed } }) return Primary.Complete
            val label = live?.let { "Back to set ${it.setIndex + 1} · ${focus.heading}" } ?: "Back to ${focus.heading}"
            return Primary.Back(label, e.id)
        }
        if (live == null) {
            val next = ordered.getOrNull(index + 1)
            return Primary.Next(next?.let { "Next: ${heading(it, s)}" } ?: "Show all exercises", next?.id)
        }
        if (e.kind == LoggingKind.HOLD) {
            return focus.hold?.let { Primary.StopHold(live.id, it.startedAt) }
                ?: Primary.StartHold("Start hold, set ${live.setIndex + 1}", live.id)
        }
        // Frame 05: a superset says who follows when no rest comes between.
        val after = afterLog(logged(draft, e.id, live.id) { it }, e.id)
        val then =
            ordered
                .firstOrNull { it.id == after.current }
                ?.takeIf { after.rest == RestKind.NONE && it.id != e.id }
                ?.let { " · then ${heading(it, s)}" }
                .orEmpty()
        return Primary.LogSet("Log set ${live.setIndex + 1}$then", live.id)
    }

    private fun logged(
        draft: Session,
        exerciseId: String,
        setId: String,
        patch: (ExerciseSet) -> ExerciseSet,
    ) = draft.copy(
        exercises =
            draft.exercises.map { e ->
                if (e.id != exerciseId) return@map e
                e.copy(sets = e.sets.map { if (it.id == setId) patch(it).copy(completed = true) else it })
            },
    )

    /** Every edit starts from the newest draft, never from what the last emission happened to hold. */
    private fun base(): Session? = latest ?: row?.draft

    private suspend fun save(updated: Session): Boolean {
        val version = row?.version ?: return false
        undo = null
        note = null
        record = null
        error = null
        saving = true
        latest = updated
        pending += 1
        return try {
            writeQueue.withLock { update(id, updated, clock(), version) }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (caught: Exception) {
            // Keep a newer queued draft when an earlier write is refused.
            if (latest === updated) latest = null
            error = caught.message?.let { formatWeightError(it, model.value?.unit ?: WeightUnit.KG) } ?: SAVE_FAILED
            false
        } finally {
            pending -= 1
            saving = pending > 0
        }
    }

    private fun changeExercise(
        exerciseId: String,
        change: (SessionExercise) -> SessionExercise,
    ) {
        val from = base() ?: return
        viewModelScope.launch {
            save(from.copy(exercises = from.exercises.map { if (it.id == exerciseId) change(it) else it }))
        }
    }

    fun changeSet(
        exerciseId: String,
        setId: String,
        patch: (ExerciseSet) -> ExerciseSet,
    ) = changeExercise(exerciseId) { e -> e.copy(sets = e.sets.map { if (it.id == setId) patch(it) else it }) }

    fun setWeight(
        exerciseId: String,
        setId: String,
        weightKg: Double?,
    ) = changeSet(exerciseId, setId) { it.copy(weightKg = weightKg) }

    fun setType(
        exerciseId: String,
        setId: String,
        type: SetType,
    ) = changeSet(exerciseId, setId) { it.copy(setType = type) }

    fun setNote(
        exerciseId: String,
        setId: String,
        note: String?,
    ) = changeSet(exerciseId, setId) { it.copy(note = note) }

    fun addWarmups(
        exerciseId: String,
        rungs: List<WarmupRung>,
    ) = changeExercise(exerciseId) { withWarmups(it, rungs, mintId, equipmentOf(it.exerciseId)) }

    private fun equipmentOf(catalogueId: String?) = catalogueId?.let { model.value?.catalogue?.get(it) }?.equipment

    /** "Not here today": hidden from this session's chips only; nothing about the set changes. */
    fun hideToday(weightKg: Double) {
        viewModelScope.launch { prefs.addMissingToday(id, weightKg) }
    }

    fun showAgain() {
        val hidden = model.value?.hidden ?: return
        viewModelScope.launch { hidden.forEach { prefs.restoreToday(id, it) } }
    }

    private fun changeRest(change: (RestTimer, Long) -> RestTimer?) {
        val timer = model.value?.rest ?: return
        viewModelScope.launch { prefs.setRestTimer(change(timer, clock().toEpochMilliseconds())) }
    }

    fun adjustRest(seconds: Int) = changeRest { timer, now -> adjust(timer, seconds, now) }

    fun pauseRest() = changeRest { timer, now -> pause(timer, now) }

    fun resumeRest() = changeRest { timer, now -> resume(timer, now) }

    /** Skip, Done and Start set n: the rest is over either way. */
    fun stopRest() = changeRest { _, _ -> null }

    private fun edit(change: (Session) -> Session) {
        val from = base() ?: return
        viewModelScope.launch { save(change(from)) }
    }

    private fun currentId() = model.value?.let { it.exercises.getOrNull(it.currentIndex)?.id }

    /** Port of `SessionPage#remove`: the removal is written, then offered back for 6 s. */
    private fun remove(
        label: String,
        change: (Session) -> Session,
    ) {
        val from = base() ?: return
        val version = row?.version ?: return
        val was = currentId()
        val index = model.value?.currentIndex ?: 0
        val updated = change(from)
        viewModelScope.launch {
            if (!save(updated)) return@launch
            val left = updated.exercises.sortedBy { it.orderIndex }
            if (left.none { it.id == was }) current.value = (left.getOrNull(index) ?: left.getOrNull(index - 1))?.id
            undo = Undo(from, was, label, version)
        }
    }

    fun removeExercise(
        exerciseId: String,
        label: String,
    ) = remove(label) { it.copy(exercises = withoutExercise(it.exercises, exerciseId)) }

    fun removeSet(
        exerciseId: String,
        setId: String,
        label: String,
    ) = remove(label) { draft ->
        draft.copy(exercises = draft.exercises.map { if (it.id == exerciseId) withoutSet(it, setId) else it })
    }

    /** A pull that moves the row on clears [undo] as it lands, so the snapshot is still the row's here. */
    fun restore() {
        val snapshot = undo ?: return
        viewModelScope.launch { if (save(snapshot.draft)) current.value = snapshot.current }
    }

    /** The 6 s are up. */
    fun dropUndo() {
        undo = null
    }

    fun moveBlock(
        from: Int,
        to: Int,
    ) = edit { it.copy(exercises = moveBlock(it.exercises, from, to)) }

    /** The picker's choice: a new exercise, or [swapping]'s replacement; either is then shown. */
    fun pick(
        choice: ExerciseChoice,
        swapping: String?,
    ) {
        val from = base() ?: return
        val equipment = equipmentOf((choice as? ExerciseChoice.Catalogue)?.exerciseId)
        val result =
            swapping?.let { swapExercise(from, it, choice, mintId, equipment) } ?: addExercise(from, choice, mintId)
        viewModelScope.launch {
            if (save(result.draft)) result.current?.let(::focus)
        }
    }

    /** Per-set reps belong to strength alone; the server refuses them on cardio or a hold. */
    fun setKind(
        exerciseId: String,
        kind: LoggingKind,
    ) = changeExercise(exerciseId) {
        it.copy(kind = kind, targetSetReps = if (kind == LoggingKind.STRENGTH) it.targetSetReps else null)
    }

    /** The cue is this session's copy: the routine keeps its own. */
    fun setCue(
        exerciseId: String,
        text: String,
    ) = changeExercise(exerciseId) { it.copy(note = text.ifEmpty { null }) }

    fun setDate(performedOn: String) = edit { it.copy(performedOn = performedOn) }

    fun setPlace(placeId: String?) = edit { it.copy(placeId = placeId) }

    fun setSessionNote(text: String) = edit { it.copy(note = text.ifEmpty { null }) }

    /** Behind every write in flight, so the completion is built on the last of them. */
    fun complete() {
        val version = row?.version ?: return
        val effort = base()?.perceivedEffort
        undo = null
        error = null
        val resting = model.value?.rest != null
        viewModelScope.launch {
            pending += 1
            try {
                writeQueue.withLock { complete(id, clock(), version, effort) }
                if (resting) prefs.setRestTimer(null)
                note = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                error =
                    caught.message?.let { formatWeightError(it, model.value?.unit ?: WeightUnit.KG) }
                        ?: "Could not complete session"
            } finally {
                pending -= 1
                // The stored row, not the cached draft, now carries the status. The model's own reset
                // needs an emission after this point; this one does not.
                latest = null
            }
        }
    }

    fun dropRecord() {
        record = null
    }

    /** The record [set] sets, judged against [earlier] and today's sets before it: the PWA's `bestRecord`. */
    private fun bestOf(
        session: Session,
        e: SessionExercise,
        set: ExerciseSet,
    ): RecordBest? {
        val exerciseId = e.exerciseId ?: return null
        val index = exerciseSets(session, exerciseId).indexOfFirst { it.id == set.id }
        val hits = recordsForSet(set, exerciseId, poolFor(earlier, session, exerciseId, index))
        return RECORD_ORDER.firstNotNullOfOrNull { type -> hits.firstOrNull { it.type == type } }
    }

    private fun recordsOf(draft: Session): Map<String, RecordBest> =
        draft.exercises
            .flatMap { e ->
                e.sets.mapNotNull { set -> bestOf(draft, e, set)?.let { set.id to it } }
            }.toMap()

    /** Behind every write in flight, like [complete]; the session opens again in Focus. */
    fun reopen() {
        val version = row?.version ?: return
        undo = null
        error = null
        viewModelScope.launch {
            pending += 1
            try {
                writeQueue.withLock { reopen(id, clock(), version) }
                showView(SessionView.FOCUS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                error =
                    caught.message?.let { formatWeightError(it, model.value?.unit ?: WeightUnit.KG) }
                        ?: "Could not reopen"
            } finally {
                // No cache to clear: [complete] already did, and nothing writes while read only.
                pending -= 1
            }
        }
    }

    /** Behind every write in flight; [onDeleted] leaves the screen. */
    fun delete(onDeleted: () -> Unit) {
        error = null
        val resting = model.value?.rest != null
        viewModelScope.launch {
            try {
                writeQueue.withLock { delete(id, clock()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (caught: Exception) {
                error = caught.message ?: "Could not delete session"
                return@launch
            }
            if (resting) prefs.setRestTimer(null)
            onDeleted()
        }
    }

    fun addSet(exerciseId: String) =
        changeExercise(exerciseId) { e ->
            e.copy(sets = e.sets + nextSet(e.sets, mintId, equipmentOf(e.exerciseId)))
        }

    fun focus(exerciseId: String) {
        current.value = exerciseId
        showView(SessionView.FOCUS)
    }

    fun showList() = showView(SessionView.LIST)

    /** The injected clock, for the screen's per-second ticker. */
    fun nowMs() = clock().toEpochMilliseconds()

    fun move(delta: Int) {
        val m = model.value ?: return
        m.exercises.getOrNull(m.currentIndex + delta)?.let { current.value = it.id }
    }

    fun primary() {
        when (val action = model.value?.primary ?: return) {
            is Primary.LogSet -> {
                log(action.setId)
            }

            is Primary.StartHold -> {
                viewModelScope.launch { prefs.setHoldTimer(HoldTimer(action.setId, clock().toEpochMilliseconds())) }
            }

            is Primary.StopHold -> {
                stopHold(action)
            }

            is Primary.Next -> {
                action.exerciseId?.let { current.value = it } ?: showView(SessionView.LIST)
            }

            is Primary.Back -> {
                focus(action.exerciseId)
            }

            Primary.Complete -> {
                complete()
            }
        }
    }

    private fun stopHold(action: Primary.StopHold) {
        val held =
            max(1, elapsedSeconds(HoldTimer(action.setId, action.startedAt), clock().toEpochMilliseconds()).toInt())
        log(action.setId, onSaved = { prefs.setHoldTimer(null) }) { it.copy(durationSeconds = held) }
    }

    fun log(
        setId: String,
        onSaved: suspend () -> Unit = {},
        patch: (ExerciseSet) -> ExerciseSet = { it },
    ) {
        val from = base() ?: return
        val exercise = from.exercises.firstOrNull { e -> e.sets.any { it.id == setId } } ?: return
        val target = exercise.sets.first { it.id == setId }
        // A second tap on the same set, before the first write has re-rendered, must not log it twice.
        if (target.completed) return
        val updated = logged(from, exercise.id, setId, patch)
        val done =
            updated.exercises
                .first { it.id == exercise.id }
                .sets
                .first { it.id == setId }
        viewModelScope.launch {
            if (!save(updated)) return@launch
            onSaved()
            bestOf(updated, exercise, done)?.let { best ->
                val name =
                    model.value?.let { m ->
                        m.headings.getOrNull(m.exercises.indexOfFirst { it.id == exercise.id })
                    }
                record = RecordNote(setId, name ?: "Exercise", best)
            }
            val result = afterLog(updated, exercise.id)
            current.value = result.current
            if (result.rest == RestKind.DONE) {
                showView(SessionView.LIST)
                note = ALL_LOGGED
            }
            if (result.rest != RestKind.NONE) startRest(result.rest, done, exercise)
        }
    }

    private suspend fun startRest(
        kind: RestKind,
        set: ExerciseSet,
        exercise: SessionExercise,
    ) {
        val rest = defaults ?: return
        val seconds = restFor(kind, set, exercise, rest) ?: return
        val total = seconds * 1000L
        prefs.setRestTimer(RestTimer(id, clock().toEpochMilliseconds() + total, null, total))
    }
}
