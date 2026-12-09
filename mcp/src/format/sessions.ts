import type { components } from '../api/types.js'
import { block, count, has, labelled, pageText, parts, seconds } from './text.js'

type Schemas = components['schemas']
type SetRow = Schemas['ExerciseSetResponse']

export function formatSessionPage(response: Schemas['CursorPageWorkoutSessionSummary']): string {
  const lines = (response.items ?? []).map((s) =>
    parts([
      `${s.performedOn ?? 'undated'} (id ${s.id ?? 'unknown'})`,
      s.status,
      count(s.exerciseCount, 'exercise'),
    ]),
  )
  return pageText(lines, 'No workout sessions found.', response.nextCursor, response.hasMore)
}

/** One set as a line; shared by session reads and write previews (request and response sets share this shape). */
export function formatSet(s: SetRow): string {
  // A stored set always carries perSide; only a write preview can leave it to the server's dumbbell default.
  const side = s.perSide === true ? ' per side' : s.perSide == null ? ' (per hand if a dumbbell exercise)' : ''
  const load = has(s.weightKg) ? `${s.weightKg} kg${side}` : undefined
  const lift = has(s.reps) ? parts([`${s.reps}`, load], ' x ') : load
  return parts(
    [
      s.setType,
      lift ?? s.repsLabel,
      seconds(s.durationSeconds),
      has(s.distanceKm) ? `${s.distanceKm} km` : undefined,
      labelled('rpm', s.rpm),
      labelled('RIR', s.rir),
      labelled('RPE', s.rpe),
      seconds(s.restSeconds) && `rest ${seconds(s.restSeconds)}`,
      s.completed === false ? 'not completed' : undefined,
      s.note,
    ],
    ', ',
  )
}

/** A session's or routine's exercises in stored order; a position is index + 1. */
export function orderedExercises<E extends { orderIndex?: number | null }>(s: { exercises?: readonly E[] | null }): E[] {
  return [...(s.exercises ?? [])].sort((a, b) => (a.orderIndex ?? 0) - (b.orderIndex ?? 0))
}

/** An exercise's sets in stored order; a position is index + 1. */
export function orderedSets<S extends { setIndex?: number | null }>(e: { sets?: readonly S[] | null }): S[] {
  return [...(e.sets ?? [])].sort((a, b) => (a.setIndex ?? 0) - (b.setIndex ?? 0))
}

function formatSessionExercise(e: Schemas['SessionExerciseResponse'], index: number): string[] {
  const target = parts(
    [
      has(e.targetSets) || has(e.targetReps) ? `${e.targetSets ?? '?'} x ${e.targetReps ?? '?'}` : undefined,
      has(e.targetWeightKg) ? `${e.targetWeightKg} kg` : undefined,
      seconds(e.targetDurationSeconds),
    ],
    ', ',
  )
  const plan = e.targetSetReps != null && e.targetSetReps.length > 0
    ? `plan ${e.targetSetReps.join(' / ')}`
    : labelled('target', target)
  const head = parts([
    `#${index + 1} ${e.customName ?? 'exercise'} (exerciseId ${e.exerciseId ?? 'custom'})`,
    e.kind,
    e.bodyweight === true ? 'bodyweight' : undefined,
    plan,
    labelled('note', e.note),
  ])
  return [head, ...orderedSets(e).map((s, i) => `    set ${i + 1}: ${formatSet(s)}`)]
}

export function formatSession(s: Schemas['WorkoutSessionResponse']): string {
  return block([
    `Session ${s.performedOn ?? 'undated'} (id ${s.id ?? 'unknown'}), version ${s.version ?? 'unknown'}`,
    parts([s.status, labelled('duration', seconds(s.durationSeconds)), labelled('effort', s.perceivedEffort)]),
    labelled('Note', s.note),
    labelled('Routine', s.routineId),
    labelled('Place', s.placeId),
    ...orderedExercises(s).flatMap((e, i) => formatSessionExercise(e, i)),
  ])
}

export function formatLastValues(
  response: Schemas['LastValuesResponse'],
  requestedIds: readonly string[],
): string {
  const byId = new Map((response.items ?? []).flatMap((i) => (i.exerciseId == null ? [] : [[i.exerciseId, i] as const])))
  return requestedIds
    .map((id) => {
      const item = byId.get(id)
      if (item === undefined) return `${id}: no visible completed history`
      const head = `${id}: last on ${item.performedOn ?? 'unknown date'}${item.sessionId == null ? '' : ` (session ${item.sessionId})`}`
      const top = item.topSet === undefined ? undefined : `  top set: ${formatSet(item.topSet)}`
      const sets = (item.sets ?? []).map((s, i) => `  set ${i + 1}: ${formatSet(s)}`)
      return block([head, top, ...sets])
    })
    .join('\n')
}
