import type { WarmupRung } from './warmups'
import type { ExerciseChoice } from '../exercise/ExercisePicker'
import { clearDangling, groupAdjacent } from '../../lib/supersets'
import { defaultPerSide } from './kinds'
import type { SessionDraft, SessionExerciseDraft, SetDraft } from './types'

export function fromChoice(choice: ExerciseChoice): Pick<SessionExerciseDraft, 'exerciseId' | 'customName' | 'kind' | 'bodyweight'> {
  return {
    exerciseId: choice.kind === 'catalogue' ? choice.exerciseId : null,
    customName: choice.kind === 'custom' ? choice.customName : null,
    kind: choice.kind === 'catalogue' ? choice.defaultKind : 'STRENGTH',
    bodyweight: false,
  }
}

export function addExercise(draft: SessionDraft, choice: ExerciseChoice, mintId: () => string) {
  const added: SessionExerciseDraft = {
    ...fromChoice(choice), id: mintId(), orderIndex: draft.exercises.length, sets: [], supersetGroup: null,
    targetSets: null, targetReps: null, targetSetReps: null, targetWeightKg: null, targetDurationSeconds: null,
    targetRestSeconds: null, note: null,
  }
  const ordered = [...draft.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  return { draft: { ...draft, exercises: renumberExercises([...ordered, added]) }, current: added.id }
}

export function liveSetIndex(exercise: SessionExerciseDraft): number | null {
  const index = exercise.sets.findIndex((set) => !set.completed)
  return index < 0 ? null : index
}

export function firstCurrent(draft: SessionDraft): string | null {
  const ordered = [...draft.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  return (ordered.find((exercise) => liveSetIndex(exercise) != null) ?? ordered[0])?.id ?? null
}

export function afterLog(draft: SessionDraft, exerciseId: string): {
  current: string | null
  rest: 'none' | 'sets' | 'units' | 'done'
} {
  const blocks = groupAdjacent(draft.exercises)
  const blockIndex = blocks.findIndex((block) => block.exercises.some((e) => e.id === exerciseId))
  const block = blocks[blockIndex]
  const pending = (e: SessionExerciseDraft) => liveSetIndex(e) != null
  if (!draft.exercises.some(pending)) return { current: null, rest: 'done' }
  if (block == null) return { current: firstCurrent(draft), rest: 'none' }
  const memberIndex = block.exercises.findIndex((e) => e.id === exerciseId)
  const nextMember = block.exercises.slice(memberIndex + 1).find(pending)
  if (nextMember != null) return { current: nextMember.id, rest: 'none' }
  const nextRound = block.exercises.find(pending)
  if (nextRound != null) return { current: nextRound.id, rest: 'sets' }
  const nextUnit = blocks.slice(blockIndex + 1).flatMap((unit) => unit.exercises).find(pending)
  return nextUnit != null
    ? { current: nextUnit.id, rest: 'units' }
    : { current: firstCurrent(draft), rest: 'sets' }
}

export const renumberSets = (sets: SetDraft[]) => sets.map((set, setIndex) => ({ ...set, setIndex }))
const renumberExercises = (exercises: SessionExerciseDraft[]) => exercises.map((exercise, orderIndex) => ({
  ...exercise, orderIndex, sets: renumberSets(exercise.sets),
}))

export function moveBlock(exercises: SessionExerciseDraft[], from: number, to: number): SessionExerciseDraft[] {
  const originalBlocks = groupAdjacent(exercises)
  const keys = originalBlocks.map((block) => block.supersetGroup).filter((key) => key != null)
  // Separate runs may share a key; existing exercise UUIDs keep those blocks distinct after a move.
  const blocks = new Set(keys).size === keys.length ? originalBlocks : originalBlocks.map((block) => ({
    ...block,
    exercises: block.supersetGroup == null ? block.exercises : block.exercises.map((exercise) => ({
      ...exercise, supersetGroup: block.exercises[0]!.id,
    })),
  }))
  const moved = blocks[from]
  if (moved == null || to < 0 || to >= blocks.length) return exercises
  const without = blocks.filter((_block, index) => index !== from)
  without.splice(to, 0, moved)
  return clearDangling(renumberExercises(without.flatMap((block) => block.exercises)))
}

export function removeSet(exercise: SessionExerciseDraft, setId: string): SessionExerciseDraft {
  return { ...exercise, sets: renumberSets(exercise.sets.filter((set) => set.id !== setId)) }
}

export function removeExercise(exercises: SessionExerciseDraft[], id: string): SessionExerciseDraft[] {
  const ordered = [...exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  return clearDangling(renumberExercises(ordered.filter((exercise) => exercise.id !== id)))
}

export function swapExercise(draft: SessionDraft, exerciseId: string, choice: ExerciseChoice, mintId: () => string,
  equipment?: string | null): {
  draft: SessionDraft
  current: string | null
} {
  const ordered = [...draft.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
  const index = ordered.findIndex((exercise) => exercise.id === exerciseId)
  const old = ordered[index]
  if (old == null) return { draft, current: firstCurrent(draft) }
  const completed = old.sets.filter((set) => set.completed)
  const split = completed.length > 0
  const chosen = fromChoice(choice)
  const perSide = choice.kind === 'catalogue' && defaultPerSide(equipment)
  const replacement: SessionExerciseDraft = {
    ...old,
    id: split ? mintId() : old.id,
    ...chosen,
    note: null,
    // Per-set reps belong to STRENGTH only; the server refuses them on HOLD or CARDIO.
    targetSetReps: chosen.kind === 'STRENGTH' ? old.targetSetReps : null,
    targetWeightKg: null,
    // A set moving to a new entry gets a new id: the server reconciles set ids per exercise, and
    // the old id still names a stored row under the old entry.
    sets: renumberSets(old.sets.filter((set) => !set.completed)
      .map((set) => ({ ...set, id: split ? mintId() : set.id, weightKg: null, perSide }))),
  }
  ordered.splice(index, 1, replacement)
  if (split) {
    const group = groupAdjacent(draft.exercises).find((block) => block.exercises.some((e) => e.id === old.id))!
    const firstIndex = ordered.findIndex((e) => e.id === group.exercises[0]!.id)
    ordered.splice(firstIndex < 0 ? index : firstIndex, 0, {
      ...old, supersetGroup: null, sets: renumberSets(completed),
    })
  }
  return { draft: { ...draft, exercises: renumberExercises(ordered) }, current: replacement.id }
}

export function addWarmups(exercise: SessionExerciseDraft, rungs: WarmupRung[], mintId: () => string,
  equipment?: string | null): SessionExerciseDraft {
  if (exercise.sets.some(set => set.completed || set.setType === 'WARMUP') || exercise.sets.length + rungs.length > 100) return exercise
  const warmups: SetDraft[] = rungs.map(({ weightKg, reps }) => ({
    id: mintId(), setIndex: 0, setType: 'WARMUP', weightKg, reps, completed: false,
    perSide: exercise.sets[0]?.perSide ?? defaultPerSide(equipment), repsLabel: null, durationSeconds: null,
    distanceKm: null, rpm: null, rir: null, rpe: null, note: null,
    restSeconds: null,
  }))
  return { ...exercise, sets: renumberSets([...warmups, ...exercise.sets]) }
}

const NEW_SET_DEFAULTS = {
  reps: null, repsLabel: null, weightKg: null, durationSeconds: null,
  distanceKm: null, rpm: null, restSeconds: null, note: null, setType: 'WORKING' as const,
}

/**
 * The next set of a working exercise is almost always the same load, so carry the last set's
 * values forward rather than making the user retype them under a bar. Effort (`rir`/`rpe`),
 * `completed`, the set's type and its note never carry forward: they describe the set actually
 * performed, so each new set starts as a plain working set.
 */
export function nextSet(sets: SetDraft[], mintId: () => string, equipment?: string | null): SetDraft {
  const last = sets[sets.length - 1]
  return {
    ...(last ?? NEW_SET_DEFAULTS),
    perSide: last?.perSide ?? defaultPerSide(equipment),
    id: mintId(),
    setIndex: sets.length,
    rir: null,
    rpe: null,
    completed: false,
    setType: 'WORKING',
    note: null,
  }
}
