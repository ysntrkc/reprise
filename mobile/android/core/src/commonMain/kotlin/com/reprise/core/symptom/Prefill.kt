package com.reprise.core.symptom

/** Spec §3.4: the custom-exercise snapshot on a symptom holds at most 120 characters. */
const val CUSTOM_NAME_MAX = 120

/** A session exercise's free-text name, cut to what a symptom can hold. */
fun customNameSnapshot(name: String?): String? = name?.take(CUSTOM_NAME_MAX)

data class ExerciseLinkable(
    val exerciseId: String? = null,
    val customName: String? = null,
)

/** The exercise half of a prefill: present (even as two nulls) only when an exercise was named. */
data class PrefillExercise(
    val relatedExerciseId: String?,
    val customExerciseName: String?,
)

data class SymptomPrefill(
    val occurredOn: String,
    val relatedSessionId: String,
    val exercise: PrefillExercise? = null,
)

/** A catalogue exercise links by id; a free-text one by its name, cut to 120 characters. */
fun sessionPrefill(
    sessionId: String,
    performedOn: String,
    exercise: ExerciseLinkable? = null,
): SymptomPrefill {
    val linked =
        when {
            exercise == null -> null
            exercise.exerciseId != null -> PrefillExercise(exercise.exerciseId, null)
            else -> PrefillExercise(null, customNameSnapshot(exercise.customName))
        }
    return SymptomPrefill(performedOn, sessionId, linked)
}
