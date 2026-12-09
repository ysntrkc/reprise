package com.reprise.app.routine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.uuidV7
import com.reprise.core.MirrorRow
import com.reprise.core.routine.RoutineDraft
import com.reprise.core.routine.RoutineUpdate
import com.reprise.core.routine.defaultRoutineName
import com.reprise.core.routine.parseRoutine
import com.reprise.core.routine.planRoutineUpdate
import com.reprise.core.routine.routineChangedSince
import com.reprise.core.routine.routineFromSession
import com.reprise.core.routine.stripJava
import com.reprise.core.session.Session
import com.reprise.core.session.SessionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Instant

private const val UPDATE_FAILED = "Could not update the routine on this phone. Try again."

/** The preview and version must come from the same snapshot, even if a pull lands while it is open. */
data class SessionRoutinePreview(
    val session: Session,
    val target: MirrorRow?,
    val draft: RoutineDraft,
    val baseline: RoutineDraft? = null,
    val plan: RoutineUpdate? = null,
    val changedSince: Boolean = false,
) {
    val writable get() = plan?.let { !it.unchanged && !it.empty } ?: true
}

class RoutineFromSessionViewModel(
    private val writes: RoutineWrites,
    private val drafts: RoutineDraftStore,
    private val clock: () -> Instant,
) : ViewModel() {
    var preview by mutableStateOf<SessionRoutinePreview?>(null)
        private set
    var name by mutableStateOf("")
        private set
    var hasDraft by mutableStateOf(false)
        private set
    var draftReady by mutableStateOf(true)
        private set
    var saving by mutableStateOf(false)
        private set
    var nameError by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun open(
        session: Session,
        target: MirrorRow? = null,
    ) {
        if (preview != null || session.status != SessionStatus.COMPLETED) return
        name = defaultRoutineName(session)
        nameError = false
        error = null
        hasDraft = false
        val shown =
            try {
                buildPreview(session, target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = UPDATE_FAILED
                return
            }
        preview = shown
        draftReady = target == null || !shown.writable
        if (target != null && shown.writable) {
            viewModelScope.launch {
                try {
                    val stored = drafts.read(target.id)
                    if (preview === shown) {
                        hasDraft = stored != null
                        draftReady = true
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (preview === shown) error = UPDATE_FAILED
                }
            }
        }
    }

    private fun buildPreview(
        session: Session,
        target: MirrorRow?,
    ): SessionRoutinePreview {
        val baseline = target?.let { parseRoutine(it.data) }
        val plan = baseline?.let { planRoutineUpdate(it, session, ::uuidV7) }
        val updatedAt = (target?.data?.get("updatedAt") as? JsonPrimitive)?.contentOrNull
        val clientUpdatedAt = (target?.data?.get("clientUpdatedAt") as? JsonPrimitive)?.contentOrNull
        val changed =
            target?.let { row ->
                val stamp = row.updatedAt ?: updatedAt ?: return@let false
                routineChangedSince(stamp, clientUpdatedAt, session)
            } ?: false
        return SessionRoutinePreview(
            session,
            target,
            plan?.draft ?: routineFromSession(session, name, ::uuidV7),
            baseline,
            plan,
            changed,
        )
    }

    fun changeName(value: String) {
        name = value.take(120)
        nameError = false
    }

    fun close() {
        if (!saving) {
            preview = null
            error = null
        }
    }

    fun submit(onOpen: (String, String, Boolean) -> Unit) {
        val shown = preview ?: return
        if (saving || !draftReady || !shown.writable) return
        val trimmed = stripJava(name)
        val target = shown.target
        if (target == null && trimmed.isEmpty()) {
            nameError = true
            return
        }
        saving = true
        error = null
        viewModelScope.launch {
            val id =
                try {
                    if (target == null) {
                        writes.saveFromSession(shown.session, trimmed, clock())
                    } else {
                        writes.updateFromSession(
                            target.id,
                            checkNotNull(shown.baseline),
                            shown.session,
                            clock(),
                            target.version,
                        )
                        target.id
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error =
                        if (target == null) {
                            "Could not save the routine on this phone. Try again."
                        } else {
                            UPDATE_FAILED
                        }
                    return@launch
                } finally {
                    saving = false
                }
            preview = null
            onOpen(id, shown.session.performedOn, target != null)
        }
    }
}
