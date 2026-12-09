package com.reprise.app.symptom

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.reprise.core.api.model.SymptomEntryPayload
import com.reprise.core.api.model.SymptomIssuePayload
import com.reprise.core.symptom.CUSTOM_NAME_MAX
import com.reprise.core.symptom.SymptomPrefill
import com.reprise.core.toIsoDate
import com.reprise.core.todayIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toJavaInstant

internal const val DESCRIPTION_MAX = 2000
private const val ISSUE_TITLE_MAX = 80

internal data class SymptomDraft(
    val entry: SymptomEntryPayload,
    val newIssue: Boolean = false,
    val issueTitle: String = "",
    val issueRegion: String? = null,
    val errors: Map<String, String> = emptyMap(),
    val saveError: String? = null,
    val saving: Boolean = false,
    val savedId: String? = null,
)

internal class SymptomEditorViewModel(
    private val id: String?,
    private val reads: SymptomReads,
    private val writes: SymptomWrites,
    private val clock: () -> Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
    prefill: SymptomPrefill? = null,
) : ViewModel() {
    val today: String get() = toIsoDate(todayIn(clock().toJavaInstant(), zone))

    private val currentDraft =
        MutableStateFlow(
            if (id == null) {
                SymptomDraft(
                    SymptomEntryPayload(
                        occurredOn = prefill?.occurredOn ?: today,
                        severity = 0,
                        relatedSessionId = prefill?.relatedSessionId,
                        relatedExerciseId = prefill?.exercise?.relatedExerciseId,
                        customExerciseName = prefill?.exercise?.customExerciseName,
                    ),
                )
            } else {
                null
            },
        )
    val draft = currentDraft.asStateFlow()
    private val entryMissing = MutableStateFlow(false)
    val missing = entryMissing.asStateFlow()
    val choices = reads.editorChoices()

    suspend fun load() {
        if (id == null || currentDraft.value != null || entryMissing.value) return
        val existing = reads.entry(id)
        if (existing == null) {
            entryMissing.value = true
        } else {
            currentDraft.compareAndSet(null, SymptomDraft(existing))
        }
    }

    fun setDate(day: String) = editEntry { it.copy(occurredOn = day) }

    fun setRegion(region: String?) = editEntry { it.copy(bodyRegion = region) }

    fun stepSeverity(step: Int) = editEntry { it.copy(severity = ((it.severity ?: 0) + step).coerceIn(0, 10)) }

    fun setDescription(text: String) = editEntry { it.copy(description = text.take(DESCRIPTION_MAX).ifEmpty { null }) }

    fun setSession(id: String?) = editEntry { it.copy(relatedSessionId = id) }

    fun setExercise(id: String?) =
        editEntry {
            if (it.customExerciseName.isNullOrEmpty()) {
                it.copy(
                    relatedExerciseId = id,
                    customExerciseName = null,
                )
            } else {
                it
            }
        }

    fun setExerciseName(name: String) =
        editEntry {
            if (it.relatedExerciseId ==
                null
            ) {
                it.copy(customExerciseName = name.take(CUSTOM_NAME_MAX).ifEmpty { null })
            } else {
                it
            }
        }

    fun selectIssue(
        id: String?,
        newIssue: Boolean = false,
    ) = editDraft { it.copy(entry = it.entry.copy(issueId = if (newIssue) null else id), newIssue = newIssue) }

    fun setIssueTitle(title: String) = editDraft { it.copy(issueTitle = title.take(ISSUE_TITLE_MAX)) }

    fun setIssueRegion(region: String?) = editDraft { it.copy(issueRegion = region) }

    fun submit() {
        viewModelScope.launch { save() }
    }

    internal suspend fun save() {
        val draft = currentDraft.value ?: return
        if (draft.saving || draft.savedId != null) return
        if (!currentDraft.compareAndSet(draft, draft.copy(saving = true, errors = emptyMap(), saveError = null))) return
        try {
            val result = write(draft, clock())
            currentDraft.value =
                when (result) {
                    is SymptomResult.Saved -> draft.copy(savedId = result.id, errors = emptyMap(), saveError = null)
                    is SymptomResult.Invalid -> draft.copy(errors = result.errors, saveError = null)
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentDraft.value = draft.copy(saveError = "Could not save symptom.")
        } finally {
            currentDraft.update { it?.copy(saving = false) }
        }
    }

    private suspend fun write(
        draft: SymptomDraft,
        now: Instant,
    ): SymptomResult {
        if (!draft.newIssue) return writes.saveEntry(draft.entry, now)
        val issue =
            SymptomIssuePayload(
                title = draft.issueTitle,
                bodyRegion = draft.issueRegion,
                openedOn = draft.entry.occurredOn,
            )
        return writes.saveEntryWithNewIssue(draft.entry, issue, now)
    }

    private fun editEntry(change: (SymptomEntryPayload) -> SymptomEntryPayload) =
        editDraft { it.copy(entry = change(it.entry)) }

    private fun editDraft(change: (SymptomDraft) -> SymptomDraft) {
        currentDraft.update { if (it == null || it.saving) it else change(it) }
    }
}
