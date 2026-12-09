package com.reprise.app.routine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.uuidV7
import com.reprise.app.session.today.formatDay
import com.reprise.core.exercise.exerciseUsage
import com.reprise.core.jsRound
import com.reprise.core.place.defaultPlaceId
import com.reprise.core.routine.InvalidRoutinePlaceIdException
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineEntry
import com.reprise.core.routine.SetRows
import com.reprise.core.routine.commitCell
import com.reprise.core.routine.draftSignature
import com.reprise.core.routine.entryFromRows
import com.reprise.core.routine.missingRepsSet
import com.reprise.core.routine.parseRoutine
import com.reprise.core.routine.removeExerciseAt
import com.reprise.core.routine.reorderExercises
import com.reprise.core.routine.rowsOf
import com.reprise.core.session.ExerciseChoice
import com.reprise.core.session.LoggingKind
import com.reprise.core.session.isLinkedAt
import com.reprise.core.session.linkAt
import com.reprise.core.session.unlinkAt
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.fromDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Instant

private const val SAVE_FAILED = "Could not save. Your changes are still here — try again."
private const val NOTICE_SHOWN = "routineSessionNoticeShown"
private const val MAX_SETS = 100

class RoutineEditorViewModel(
    val id: String?,
    reads: MirrorReads,
    unit: Flow<WeightUnit>,
    private val writes: RoutineWrites,
    private val drafts: RoutineDraftStore,
    private val clock: () -> Instant,
    private val savedState: SavedStateHandle,
    private val sessionDay: String? = null,
    val updatedFromSession: Boolean = false,
) : ViewModel() {
    val catalogue = reads.exercises().map { it.items }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places = reads.places(includeArchived = true).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val usage =
        reads
            .sessions()
            .map { exerciseUsage(it.entries) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), exerciseUsage(emptyList()))
    val weightUnit = unit.stateIn(viewModelScope, SharingStarted.Eagerly, WeightUnit.KG)

    private val draftId = id ?: "new"
    private val disk = Mutex()
    private var baseline = RoutineDraft("")
    var basedOnVersion by mutableStateOf<Int?>(null)
        private set
    var draft by mutableStateOf<RoutineDraft?>(null)
        private set
    var pendingDraft by mutableStateOf<StoredRoutineDraft?>(null)
        private set
    var dirty by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var draftError by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var savedId by mutableStateOf<String?>(null)
        private set
    var openEntries by mutableStateOf(emptySet<String>())
        private set
    var invalidEntryId by mutableStateOf<String?>(null)
        private set

    val routineName: String
        get() = baseline.name.ifBlank { draft?.name.orEmpty().ifBlank { "this routine" } }

    init {
        viewModelScope.launch {
            try {
                val initial =
                    if (id == null) {
                        // Use the first settled Room result, rather than the state flow's empty initial value.
                        val default =
                            combine(reads.places(), reads.sessions()) { known, history ->
                                defaultPlaceId(known.map { it.place }, history.entries.map { it.draft })
                            }.first()
                        RoutineDraft("", placeId = default)
                    } else {
                        val row =
                            reads
                                .routines(includeArchived = true)
                                .map { rows ->
                                    rows.find { it.id == id }.also { if (it == null) loadError = "Routine not found." }
                                }.first { it != null }!!
                        loadError = null
                        basedOnVersion = row.version
                        val values = parseRoutine(row.data)
                        values.copy(exercises = values.exercises.sortedBy { it.orderIndex })
                    }
                baseline = initial
                val stored = drafts.read(draftId)
                pendingDraft = stored.takeIf { restorable(it, initial, id == null) }
                draft = initial
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadError = "Could not load routine."
            }
        }
    }

    val savedName get() = baseline.name

    fun takeNotice(): String? {
        val day = sessionDay ?: return null
        if (savedState.get<Boolean>(NOTICE_SHOWN) == true) return null
        val formatted = runCatching { formatDay(day) }.getOrNull() ?: return null
        savedState[NOTICE_SHOWN] = true
        val verb = if (updatedFromSession) "Updated" else "Saved"
        return "$verb from your session on $formatted. Check the targets, then use it from Train."
    }

    fun setName(name: String) = edit { it.copy(name = name.take(120)) }

    fun setPlace(placeId: String?) = edit { it.copy(placeId = placeId) }

    fun setDescription(description: String) = edit { it.copy(description = description) }

    fun toggleEntry(entryId: String) {
        openEntries = if (entryId in openEntries) openEntries - entryId else openEntries + entryId
    }

    fun setKind(
        entryId: String,
        kind: LoggingKind,
    ) = editEntry(entryId) {
        if (kind == LoggingKind.STRENGTH) {
            it.copy(kind = kind)
        } else {
            it.copy(kind = kind, targetWeightKg = null, targetSetReps = null, targetSetWeightsKg = null)
        }
    }

    fun setBodyweight(
        entryId: String,
        bodyweight: Boolean,
    ) = editEntry(entryId) { it.copy(bodyweight = bodyweight) }

    fun setNote(
        entryId: String,
        note: String,
    ) = editEntry(entryId) { it.copy(note = note) }

    fun setRest(
        entryId: String,
        seconds: Int?,
    ) = editEntry(entryId) { it.copy(targetRestSeconds = seconds?.toDouble()) }

    fun setDuration(
        entryId: String,
        seconds: Int?,
    ) = editEntry(entryId) { it.copy(targetDurationSeconds = seconds?.toDouble()) }

    fun setTimedSets(
        entryId: String,
        sets: Int?,
    ) = editEntry(entryId) { it.copy(targetSets = sets?.toDouble()) }

    fun setReps(
        entryId: String,
        index: Int,
        raw: String,
    ) = editRows(entryId) {
        it.copy(reps = commitCell(it.reps, index, raw.trim().take(20), String::isEmpty))
    }

    fun setWeight(
        entryId: String,
        index: Int,
        raw: String,
        unit: WeightUnit,
    ) = editRows(entryId) {
        val weight =
            raw
                .trim()
                .replace(',', '.')
                .toDoubleOrNull()
                ?.takeIf { value -> value.isFinite() && value >= 0 }
                ?.let { value -> fromDisplay(value, unit) }
                ?.takeIf { kg -> kg <= 9999.99 }
                ?.let { kg -> jsRound(kg * 100) / 100 }
        it.copy(weights = commitCell(it.weights, index, weight) { value -> value == null })
    }

    fun addSet(entryId: String) =
        editRows(entryId, countEdited = true) {
            if (it.reps.size >= MAX_SETS) it else SetRows(it.reps + it.reps.last(), it.weights + it.weights.last())
        }

    fun removeSet(
        entryId: String,
        index: Int,
    ) = editRows(entryId, countEdited = true) {
        if (it.reps.size <= 1) {
            it
        } else {
            SetRows(it.reps.filterIndexed { i, _ -> i != index }, it.weights.filterIndexed { i, _ -> i != index })
        }
    }

    private fun editRows(
        entryId: String,
        countEdited: Boolean = false,
        transform: (SetRows) -> SetRows,
    ) = editEntry(entryId) { entry ->
        val rows = rowsOf(entry)
        val next = transform(rows)
        if (next == rows) entry else entryFromRows(entry, next, countEdited)
    }

    fun addExercise(choice: ExerciseChoice) {
        val current = draft ?: return
        if (busy || current.exercises.size >= 200) return
        val entryId = uuidV7()
        val index = current.exercises.size
        val entry =
            when (choice) {
                is ExerciseChoice.Catalogue -> {
                    RoutineEntry(entryId, exerciseId = choice.exerciseId, orderIndex = index, kind = choice.defaultKind)
                }

                is ExerciseChoice.Custom -> {
                    RoutineEntry(
                        entryId,
                        customName = choice.customName,
                        orderIndex = index,
                        kind = LoggingKind.STRENGTH,
                    )
                }
            }
        edit { it.copy(exercises = it.exercises + entry) }
        openEntries = openEntries + entryId
    }

    fun removeExercise(entryId: String) {
        edit { current ->
            val index = current.exercises.indexOfFirst { it.id == entryId }
            if (index < 0) current else current.copy(exercises = removeExerciseAt(current.exercises, index))
        }
        openEntries = openEntries - entryId
    }

    fun moveBlock(
        from: Int,
        to: Int,
    ) = edit {
        it.copy(exercises = reorderExercises(it.exercises, from, to, byBlock = true))
    }

    fun toggleArchive() {
        if (id != null) edit { it.copy(archived = it.archived != true) }
    }

    fun toggleSuperset(gap: Int) =
        edit {
            val entries = it.exercises
            val linked =
                if (isLinkedAt(
                        entries,
                        gap,
                    )
                ) {
                    unlinkAt(entries, gap, ::uuidV7)
                } else {
                    linkAt(entries, gap, ::uuidV7)
                }
            it.copy(exercises = linked)
        }

    private fun editEntry(
        entryId: String,
        transform: (RoutineEntry) -> RoutineEntry,
    ) = edit {
        it.copy(exercises = it.exercises.map { entry -> if (entry.id == entryId) transform(entry) else entry })
    }

    private fun edit(transform: (RoutineDraft) -> RoutineDraft) {
        val current = draft ?: return
        if (busy || savedId != null) return
        val next = transform(current)
        if (next == current) return
        draft = next
        dirty = draftSignature(next) != draftSignature(baseline)
        if (invalidEntryId != null) {
            invalidEntryId = null
            error = null
        }
        val changed = dirty
        val version = basedOnVersion
        if (changed) pendingDraft = null
        val hasPending = pendingDraft != null
        // Queue in tap order, so an earlier draft cannot be written after Save clears it.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            disk.withLock {
                try {
                    if (changed) {
                        drafts.write(draftId, next, version)
                    } else if (!hasPending) {
                        drafts.clear(draftId)
                    }
                    draftError = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    draftError = "Could not keep your unsaved changes on this device."
                }
            }
        }
    }

    fun restoreDraft() {
        val stored = pendingDraft ?: return
        if (busy) return
        basedOnVersion = stored.basedOnVersion
        pendingDraft = null
        val restored = stored.values.copy(exercises = stored.values.exercises.sortedBy { it.orderIndex })
        draft = restored
        dirty = draftSignature(restored) != draftSignature(baseline)
    }

    fun discardDraft(onDiscarded: () -> Unit = {}) =
        runAction("Could not discard changes. Try again.") {
            try {
                drafts.clear(draftId)
                pendingDraft = null
                draftError = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                draftError = "Could not discard the draft on this device."
            }
            onDiscarded()
        }

    fun duplicate(onCopied: (String) -> Unit) {
        val source = id ?: return
        runAction("Could not duplicate. Try again.") {
            onCopied(writes.duplicate(source, clock()))
        }
    }

    fun delete(onDeleted: () -> Unit) {
        val source = id ?: return
        runAction("Could not delete. Try again.") {
            writes.delete(source, clock(), clearDraftId = draftId)
            draftError = null
            onDeleted()
        }
    }

    private fun runAction(
        failure: String,
        action: suspend () -> Unit,
    ) {
        if (busy || savedId != null) return
        busy = true
        error = null
        viewModelScope.launch {
            disk.withLock {
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = failure
                } finally {
                    busy = false
                }
            }
        }
    }

    fun leave(onBack: () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            disk.withLock {
                busy = false
                onBack()
            }
        }
    }

    fun save() {
        val current = draft ?: return
        if (busy || savedId != null || current.name.isBlank()) return
        val unfinished =
            current.exercises.firstOrNull {
                (it.kind ?: LoggingKind.STRENGTH) == LoggingKind.STRENGTH && missingRepsSet(it) != null
            }
        if (unfinished != null) {
            openEntries = openEntries + unfinished.id
            invalidEntryId = unfinished.id
            error = "Not saved: some sets have no reps."
            return
        }
        runAction(SAVE_FAILED) {
            val version = basedOnVersion
            savedId =
                try {
                    if (id == null) {
                        writes.create(current, clock(), clearDraftId = draftId)
                    } else if (version != null) {
                        writes.update(id, current, clock(), version, clearDraftId = draftId)
                        id
                    } else {
                        error = "Could not save — the routine is still loading. Try again."
                        return@runAction
                    }
                } catch (failure: InvalidRoutinePlaceIdException) {
                    error = failure.message
                    return@runAction
                } catch (_: MissingLocalRoutineException) {
                    error = "This routine was deleted. Your changes cannot be saved to it."
                    return@runAction
                }
            baseline = current
            dirty = false
            pendingDraft = null
            draftError = null
        }
    }
}
