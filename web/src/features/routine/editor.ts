import { isUuid } from '../../lib/uuidv7'
import { clearDangling } from '../../lib/supersets'
import { resizeSets } from './perSet'
import type { RoutineDraft, RoutineExerciseDraft } from './writes'

/**
 * An untouched "sets", "reps", "rest" or "note" input submits as `NaN` (from `valueAsNumber` on an
 * empty field) or `""` — neither is a value the row should carry into the mirror or the outbox.
 *
 * `bodyweight` is deliberately not sanitised away when false. Absent and `false` mean different
 * things to the server: absent asks it to seed the flag from the catalogue's `equipment` value,
 * `false` states the answer outright.
 */
export function sanitizeExercise(exercise: RoutineExerciseDraft): RoutineExerciseDraft {
  // The server refuses a negative or fractional targetSets/targetRestSeconds the same way; zero is legal.
  const nonNegativeInteger = (value: unknown): number | undefined =>
    typeof value === 'number' && Number.isInteger(value) && value >= 0 ? value : undefined
  // The server's targetDurationSeconds is @Positive Integer: anything else would be refused on sync
  // and dead-letter the whole routine, so it is dropped here like an empty input.
  const positiveInteger = (value: unknown): number | undefined =>
    typeof value === 'number' && Number.isInteger(value) && value > 0 ? value : undefined
  const text = (value: unknown): string | undefined =>
    typeof value === 'string' && value.trim().length > 0 ? value : undefined
  const weightKg = (value: unknown): number | undefined =>
    typeof value === 'number' && Number.isFinite(value) && value >= 0 && value <= 9999.99 ? Math.round(value * 100) / 100 : undefined
  // R2/R3/A8: arrays only on a lift, and equal rows saved as the uniform form.
  const strength = (exercise.kind ?? 'STRENGTH') === 'STRENGTH'
  const count = exercise.targetSetReps?.length ?? exercise.targetSetWeightsKg?.length
  const sets = !strength ? { ...exercise, targetSetReps: undefined, targetSetWeightsKg: undefined }
    : count == null ? exercise
      : resizeSets({ ...exercise, targetSetWeightsKg: exercise.targetSetWeightsKg?.map((value) => weightKg(value) ?? null) }, count)

  return {
    ...sets,
    targetSets: nonNegativeInteger(sets.targetSets),
    targetReps: text(sets.targetReps),
    targetDurationSeconds: positiveInteger(exercise.targetDurationSeconds),
    targetRestSeconds: nonNegativeInteger(exercise.targetRestSeconds),
    targetWeightKg: weightKg(sets.targetWeightKg),
    note: text(exercise.note),
  }
}

/**
 * `place` was a closed three-value enum bound server-side to `RoutinePlace`; sub-project 8a's
 * cutover replaced it with `placeId`, a UUID referencing a `places` row, so there is no longer a
 * fixed set of values a `<select>` here could enumerate — Task 12 replaced the raw-id placeholder
 * that once stood in for it with a real picker, `PlacePicker`, wired in below through
 * `Controller`. `''` is still not a value `placeId` should carry into the mirror or the outbox: it
 * means "no selection," and the server field is optional, so `undefined` — dropped from the JSON
 * payload — is what "no selection" means there, the same way `sanitizeExercise` above drops an
 * untouched `targetSets`/`targetReps`.
 *
 * <b>The shape check below replaces a guarantee the `<select>` used to give for free, before Task
 * 12 gave it back.</b> The three-value `<select>` could only ever submit one of the enum's own
 * values or `''`, so nothing unbindable reached the server. Between that `<select>` and Task 12's
 * `PlacePicker`, this route rendered a free-text field that could submit anything — `Garage`
 * included — and that gap is what this check closed. It has to be refused *here*, before the
 * write, because the routine path has no schema anywhere else: `RoutineDraft` is a plain type, and
 * `createRoutine`/`updateRoutine` persist whatever they are handed to both the mirror and the
 * outbox. An unbindable id would then earn `MALFORMED` on push, which `ConflictReason` classifies
 * permanent — a dead letter, not a retry — and would additionally break composing a session from
 * that routine, because `compose` copies `placeId` onto the draft and `sessionDraftSchema` gates
 * that path with `z.string().uuid()`. This is the same refusal the session path already makes, in
 * the only place the routine path can make it.
 *
 * Throwing rather than silently dropping was chosen for the free-text field this replaced: the
 * user typed something and it was not a place, so the honest outcome was the save error the
 * caller's `catch` renders, with their input still on screen. `PlacePicker` can only *emit* ids
 * that exist, so nothing the user does now reaches this — but a value already on the row still
 * does. The picker finds no option matching it, the `<select>` renders with nothing selected while
 * the draft still holds it, and pressing Save arrives here. That is the path
 * `should_refuseToSave_when_theStoredPlaceIdIsNotAUuid` covers, and it is why this stayed a throw
 * rather than becoming a comment.
 */
export function sanitizeRoutine(draft: RoutineDraft): RoutineDraft {
  const trimmed = draft.placeId?.trim()
  if (trimmed !== undefined && trimmed.length > 0 && !isUuid(trimmed)) {
    throw new Error(`Not a place id: ${trimmed}`)
  }
  return {
    ...draft,
    placeId: trimmed !== undefined && trimmed.length > 0 ? trimmed : undefined,
  }
}

/**
 * Move one entry and restore both invariants: `orderIndex` dense from zero, and no superset key
 * left without an adjacent partner. The renumbering is not cosmetic — `clearDangling` groups by
 * `orderIndex`, so running it against a reordered array whose indices are stale would group by the
 * old positions and clear the wrong keys.
 */
export function reorderExercises(
  exercises: RoutineExerciseDraft[],
  from: number,
  to: number,
): RoutineExerciseDraft[] {
  const moved = exercises[from]
  if (moved === undefined || to < 0 || to >= exercises.length) return exercises
  const without = exercises.filter((_exercise, index) => index !== from)
  const reinserted = [...without.slice(0, to), moved, ...without.slice(to)]
  return clearDangling(reinserted.map((exercise, index) => ({ ...exercise, orderIndex: index })))
}

/** Remove one entry, then the same two invariants. A pair that loses a member is no longer a pair. */
export function removeExerciseAt(exercises: RoutineExerciseDraft[], index: number): RoutineExerciseDraft[] {
  const kept = exercises.filter((_exercise, position) => position !== index)
  return clearDangling(kept.map((exercise, position) => ({ ...exercise, orderIndex: position })))
}

/**
 * `orderIndex` is authored as relative order only (`docs/reprise-api-endpoints.md:814`): the
 * server renumbers densely from zero and its response is authoritative, so the editor sends
 * array position at submit time rather than trying to predict what comes back.
 *
 * `clearDangling` runs here too — the third moment, and not a redundant one: it is the guarantee
 * that holds however the draft was reached, including a routine loaded from a row an older build
 * wrote before this control existed, or one whose reorder/remove path somehow missed the rule.
 */
export function withOrderIndex(draft: RoutineDraft): RoutineDraft {
  const ordered = draft.exercises.map((exercise, index) => ({ ...sanitizeExercise(exercise), orderIndex: index }))
  return { ...sanitizeRoutine(draft), exercises: clearDangling(ordered) }
}
