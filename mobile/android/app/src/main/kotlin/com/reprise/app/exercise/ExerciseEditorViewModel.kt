package com.reprise.app.exercise

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.app.session.data.MirrorReads
import com.reprise.app.session.data.uuidV7
import com.reprise.core.exercise.CatalogueExercise
import com.reprise.core.exercise.ExerciseDraft
import com.reprise.core.session.LoggingKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val MISSING_EXERCISE = "This exercise is not on this device."
internal const val CATALOGUE_READ_ONLY =
    "This is a catalogue exercise. Catalogue exercises are shared and cannot be edited — only exercises you added yourself can be changed."

data class ExerciseForm(
    val name: String = "",
    val kind: LoggingKind = LoggingKind.STRENGTH,
    val equipment: String = "",
    val category: String = "",
    val level: String = "",
    val mechanic: String = "",
    val force: String = "",
    val primaryMuscles: String = "",
    val secondaryMuscles: String = "",
    val instructions: String = "",
) {
    fun toDraft() =
        ExerciseDraft(
            name = name,
            defaultKind = kind,
            force = force.ifEmpty { null },
            level = level.ifEmpty { null },
            mechanic = mechanic.ifEmpty { null },
            equipment = equipment.ifEmpty { null },
            category = category.ifEmpty { null },
            primaryMuscles = primaryMuscles.cleanList(','),
            secondaryMuscles = secondaryMuscles.cleanList(','),
            instructions = instructions.cleanList('\n'),
        )

    private fun String.cleanList(separator: Char) =
        split(separator).map { it.trim { c -> c.isWhitespace() || c == '\uFEFF' } }.filter(String::isNotEmpty)
}

private fun CatalogueExercise.toForm() =
    ExerciseForm(
        name,
        defaultKind,
        equipment.orEmpty(),
        category.orEmpty(),
        level.orEmpty(),
        mechanic.orEmpty(),
        force.orEmpty(),
        primaryMuscles.joinToString(","),
        secondaryMuscles.joinToString(","),
        instructions.joinToString("\n"),
    )

class ExerciseEditorViewModel(
    private val id: String?,
    reads: MirrorReads,
    connection: Flow<Boolean>,
    private val create: suspend (String, ExerciseDraft) -> Unit,
    private val update: suspend (String, ExerciseDraft, Int) -> Unit,
) : ViewModel() {
    private val createId by lazy(::uuidV7)
    private var base: CatalogueExercise? = null
    private var initial = ExerciseForm()
    var draft by mutableStateOf(if (id == null) initial else null)
        private set
    var unavailable by mutableStateOf<String?>(null)
        private set
    var online by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val editing get() = id != null
    val dirty get() = draft != null && draft != initial
    val canSave get() = online && !saving && draft?.name?.any { !it.isWhitespace() && it != '\uFEFF' } == true

    init {
        viewModelScope.launch { connection.collect { online = it } }
        if (id != null) {
            viewModelScope.launch {
                val exercise =
                    reads
                        .exercises()
                        .first()
                        .items
                        .firstOrNull { it.id == id }
                when {
                    exercise == null -> {
                        unavailable = MISSING_EXERCISE
                    }

                    exercise.ownerId == null -> {
                        unavailable = CATALOGUE_READ_ONLY
                    }

                    else -> {
                        base = exercise
                        initial = exercise.toForm()
                        draft = initial
                    }
                }
            }
        }
    }

    fun change(edit: ExerciseForm.() -> ExerciseForm) {
        if (!saving) draft = draft?.edit()
    }

    fun save(onSaved: () -> Unit) {
        if (!canSave) return
        val payload = draft?.toDraft() ?: return
        val original = base
        saving = true
        error = null
        viewModelScope.launch {
            try {
                if (original == null) create(createId, payload) else update(original.id, payload, original.version)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "The exercise could not be saved."
                saving = false
                return@launch
            }
            onSaved()
        }
    }
}
