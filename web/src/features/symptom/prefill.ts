import type { SymptomEntryInput } from './model'

/** Spec §3.4: the custom-exercise snapshot on a symptom holds at most 120 characters. */
export const CUSTOM_NAME_MAX = 120

/**
 * A session exercise's free-text name, cut to what a symptom can hold. Session names may run to
 * 160 characters; refusing the longer ones would make a mid-set quick-add unsaveable.
 */
export function customNameSnapshot(name: string | null | undefined): string | null {
  return name == null ? null : name.slice(0, CUSTOM_NAME_MAX)
}

export type ExerciseLinkable = {
  exerciseId?: string | null
  customName?: string | null
}

/**
 * Pure session-to-prefill mapping (R1, R4).
 *
 * The prefill carries relatedSessionId (the current session id) and occurredOn (the session's
 * performedOn). For an exercise added by free-text name, customExerciseName is that name (cut to
 * 120 characters) and relatedExerciseId is null. For a catalogue exercise, relatedExerciseId is
 * its id and customExerciseName is null.
 */
export function sessionPrefill(
  sessionId: string,
  performedOn: string,
  exercise?: ExerciseLinkable | null,
): Partial<SymptomEntryInput> {
  const base: Partial<SymptomEntryInput> = {
    occurredOn: performedOn,
    relatedSessionId: sessionId,
  }
  if (exercise == null) return base

  if (exercise.exerciseId != null) {
    return {
      ...base,
      relatedExerciseId: exercise.exerciseId,
      customExerciseName: null,
    }
  }

  return {
    ...base,
    relatedExerciseId: null,
    customExerciseName: customNameSnapshot(exercise.customName),
  }
}
