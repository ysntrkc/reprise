package com.reprise.app.measurement

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reprise.app.settings.OfflineException
import com.reprise.core.api.ProblemException
import com.reprise.core.api.model.BodyMeasurementResponse
import com.reprise.core.jsString
import com.reprise.core.measurement.MeasurementDraft
import com.reprise.core.measurement.MeasurementField
import com.reprise.core.measurement.keptWeightKg
import com.reprise.core.measurement.measurementDraftFromControls
import com.reprise.core.measurement.measurementDraftSchema
import com.reprise.core.measurement.typedOverExisting
import com.reprise.core.units.WeightUnit
import com.reprise.core.units.toDisplay
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.time.LocalDate

internal enum class MeasurementNotice(
    val message: String,
) {
    MERGED("A measurement already existed for this date. You are editing it now."),
    RELOADED("This measurement changed elsewhere. The server values are shown."),
}

internal class MeasurementEditor(
    private val api: MeasurementApi,
    initial: BodyMeasurementResponse?,
    val today: String,
    private val onSaved: () -> Unit,
) {
    var editing by mutableStateOf(initial)
        private set
    private var original by mutableStateOf(initial?.toDraft() ?: MeasurementDraft(today))
    private var typed by mutableStateOf(emptyMap<MeasurementField, String>())
    private var keptKg by mutableStateOf(original.values[MeasurementField.WEIGHT])
    private var enteredWeightUnit by mutableStateOf<WeightUnit?>(null)
    var day by mutableStateOf(original.measuredOn)
    var note by mutableStateOf(original.note.orEmpty())
    var errors by mutableStateOf(emptyMap<String, String>())
        private set
    var notice by mutableStateOf<MeasurementNotice?>(null)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set
    var deleteError by mutableStateOf<String?>(null)
        private set
    var confirmDelete by mutableStateOf(false)
    var saving by mutableStateOf(false)
        private set
    var deleting by mutableStateOf(false)
        private set
    val busy get() = saving || deleting

    fun value(
        field: MeasurementField,
        unit: WeightUnit,
    ): String {
        val entered = typed[field]
        if (field != MeasurementField.WEIGHT) return entered ?: original.values[field]?.let(::jsString).orEmpty()
        if (entered != null && (unit == enteredWeightUnit || keptKg?.isFinite() != true)) return entered
        return keptKg?.let { jsString(toDisplay(it, unit)) }.orEmpty()
    }

    fun type(
        field: MeasurementField,
        text: String,
        unit: WeightUnit,
    ) {
        typed = typed + (field to text)
        if (field == MeasurementField.WEIGHT) {
            keptKg = keptWeightKg(keptKg, unit, text)
            enteredWeightUnit = unit
        }
    }

    suspend fun save(
        online: Boolean,
        unit: WeightUnit,
    ) {
        if (busy || !online) return
        val parsed = measurementDraftFromControls(day, typed - MeasurementField.WEIGHT, note, unit, keptKg)
        val draft = parsed.copy(values = original.values.filterKeys { it !in typed } + parsed.values)
        errors = measurementDraftSchema(draft, today, unit)
        if (errors.isNotEmpty()) return
        saving = true
        notice = null
        saveError = null
        val row = editing
        try {
            if (row == null) {
                api.create(draft)
            } else {
                api.update(checkNotNull(row.id), checkNotNull(row.version), draft)
            }
            onSaved()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            saveError = recoverSave(failure, row, draft)
        } finally {
            saving = false
        }
    }

    fun openDelete() {
        deleteError = null
        confirmDelete = true
    }

    suspend fun delete(online: Boolean) {
        val row = editing ?: return
        if (busy || !online || !confirmDelete) return
        deleting = true
        deleteError = null
        try {
            api.delete(checkNotNull(row.id), checkNotNull(row.version))
            onSaved()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            deleteError =
                if (failure.isConflict("version-conflict")) {
                    recover("The measurement could not be loaded. Try again.") { reload(row) }
                } else {
                    failure.displayMessage("The measurement could not be deleted.")
                }
        } finally {
            deleting = false
        }
    }

    private suspend fun recoverSave(
        failure: Exception,
        row: BodyMeasurementResponse?,
        draft: MeasurementDraft,
    ): String? =
        when {
            failure.isConflict("duplicate-resource") -> {
                recover("The existing measurement could not be loaded. Try again.") { merge(draft) }
            }

            row != null && failure.isConflict("version-conflict") -> {
                recover("The measurement could not be loaded. Try again.") { reload(row) }
            }

            else -> {
                failure.displayMessage("The measurement could not be saved.")
            }
        }

    private suspend fun merge(draft: MeasurementDraft) {
        val existing =
            api.on(draft.measuredOn)?.requireComplete()
                ?: throw SerializationException("Measurement no longer exists")
        val dirty =
            buildSet {
                for (field in typed.keys) {
                    if (draft.values[field] != original.values[field]) add(field.key)
                }
                if (draft.measuredOn != original.measuredOn) add("measuredOn")
                if (draft.note != original.note) add("note")
            }
        reset(existing, typedOverExisting(existing.toDraft(), draft, dirty))
        notice = MeasurementNotice.MERGED
    }

    private suspend fun reload(row: BodyMeasurementResponse) {
        val server = api.get(checkNotNull(row.id)).requireComplete()
        reset(server, server.toDraft())
        confirmDelete = false
        notice = MeasurementNotice.RELOADED
    }

    private fun reset(
        row: BodyMeasurementResponse,
        draft: MeasurementDraft,
    ) {
        editing = row
        original = draft
        day = draft.measuredOn
        typed = emptyMap()
        keptKg = draft.values[MeasurementField.WEIGHT]
        enteredWeightUnit = null
        note = draft.note.orEmpty()
    }

    private suspend fun recover(
        fallback: String,
        action: suspend () -> Unit,
    ): String? =
        try {
            action()
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            failure.displayMessage(fallback)
        }
}

internal fun isMeasurementDay(day: String): Boolean = day.length == 10 && runCatching { LocalDate.parse(day) }.isSuccess

internal fun BodyMeasurementResponse.requireComplete(): BodyMeasurementResponse {
    if (id.isNullOrEmpty() || version == null || measuredOn?.let(::isMeasurementDay) != true) {
        throw SerializationException("Incomplete measurement")
    }
    return this
}

internal fun BodyMeasurementResponse.toDraft() =
    MeasurementDraft(
        checkNotNull(measuredOn),
        mapOf(
            MeasurementField.WEIGHT to weightKg,
            MeasurementField.BODY_FAT to bodyFatPercent,
            MeasurementField.WAIST to waistCm,
            MeasurementField.CHEST to chestCm,
            MeasurementField.HIP to hipCm,
            MeasurementField.ARM to armCm,
            MeasurementField.THIGH to thighCm,
            MeasurementField.NECK to neckCm,
        ).mapNotNull { (field, value) -> value?.let { field to it } }.toMap(),
        note,
    )

private fun Exception.isConflict(type: String): Boolean =
    this is ProblemException && problem.status == 409 &&
        (problem.type?.endsWith(type) == true || problem.code == type.uppercase().replace('-', '_'))

private fun Exception.displayMessage(fallback: String): String =
    when (this) {
        is ProblemException -> problem.detail
        is OfflineException -> MEASUREMENT_NEEDS_CONNECTION
        else -> fallback
    }
