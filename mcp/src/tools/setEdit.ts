import type { components } from '../api/types.js'
import { orderedExercises, orderedSets } from '../format/sessions.js'
import type { SetAddArgs, SetChangeArgs, SetEditArgs, SetType } from './setEditSchemas.js'

type Session = components['schemas']['WorkoutSessionResponse']
type ExerciseRead = components['schemas']['SessionExerciseResponse']
type SetRead = components['schemas']['ExerciseSetResponse']

export const MAX_SETS_PER_EXERCISE = 100

export interface ReplaceSetBody {
  id: string
  setIndex: number
  setType: SetType
  reps: number | null
  repsLabel: string | null
  weightKg: number | null
  perSide: boolean
  durationSeconds: number | null
  distanceKm: number | null
  rpm: number | null
  rir: number | null
  rpe: number | null
  restSeconds: number | null
  completed: boolean
  note: string | null
}
/** An added set: only the fields the caller gave, so the API applies its defaults. */
export type AddedSetBody = Partial<ReplaceSetBody> & { id: string; setIndex: number }
export interface ReplaceExerciseBody {
  id: string
  exerciseId: string | null
  customName: string | null
  orderIndex: number
  kind: string | null
  supersetGroup: string | null
  bodyweight: boolean
  targetSets: number | null
  targetReps: number | null
  targetSetReps: string[] | null
  targetWeightKg: number | null
  targetDurationSeconds: number | null
  targetRestSeconds: number | null
  note: string | null
  sets: (ReplaceSetBody | AddedSetBody)[]
}
export interface ReplaceSessionBody {
  performedOn: string
  placeId: string | null
  status: string
  startedAt: string | null
  completedAt: string | null
  durationSeconds: number | null
  perceivedEffort: number | null
  note: string | null
  clientUpdatedAt: string
  exercises: ReplaceExerciseBody[]
}

/** A read field as the PUT body sends it: absent becomes an explicit null. */
export const orNull = <T>(v: T | null | undefined): T | null => v ?? null
/** An override replaces the read value (null clears it); an omitted one keeps it. */
export const pick = <T>(override: T | null | undefined, current: T | null | undefined): T | null => (override === undefined ? orNull(current) : override)
const key = (exercise: number, set: number) => `${String(exercise)}:${String(set)}`
const missingExercise = (n: number, count: number) => `Exercise #${String(n)} does not exist (the session has ${String(count)}).`

function positionProblems(session: Session, args: SetEditArgs): string[] {
  const exercises = orderedExercises(session)
  const problems: string[] = []
  const seen = new Map<string, number>()
  for (const r of [...(args.changeSets ?? []), ...(args.removeSets ?? [])]) {
    const e = exercises[r.exercise - 1]
    if (e === undefined) problems.push(missingExercise(r.exercise, exercises.length))
    else if (r.set > orderedSets(e).length) problems.push(`Set ${String(r.set)} of exercise #${String(r.exercise)} does not exist (it has ${String(orderedSets(e).length)}).`)
    else seen.set(key(r.exercise, r.set), (seen.get(key(r.exercise, r.set)) ?? 0) + 1)
  }
  for (const [k, c] of seen) {
    const [n, m] = k.split(':')
    if (c > 1) problems.push(`Set ${String(m)} of exercise #${String(n)} is named more than once across changeSets and removeSets.`)
  }
  for (const a of args.addSets ?? []) if (exercises[a.exercise - 1] === undefined) problems.push(missingExercise(a.exercise, exercises.length))
  return problems
}

function countProblems(session: Session, args: SetEditArgs): string[] {
  const problems: string[] = []
  orderedExercises(session).forEach((e, i) => {
    const n = i + 1
    const removed = (args.removeSets ?? []).filter((r) => r.exercise === n).length
    const added = (args.addSets ?? []).filter((a) => a.exercise === n).length
    const total = orderedSets(e).length - removed + added
    if (total > MAX_SETS_PER_EXERCISE) problems.push(`Exercise #${String(n)} would have ${String(total)} sets; at most ${String(MAX_SETS_PER_EXERCISE)}.`)
  })
  return problems
}

function scaleProblems(session: Session, args: SetEditArgs): string[] {
  const exercises = orderedExercises(session)
  const problems: string[] = []
  for (const c of args.changeSets ?? []) {
    const read = orderedSets(exercises[c.exercise - 1]!)[c.set - 1]!
    if (pick(c.rir, read.rir) != null && pick(c.rpe, read.rpe) != null) {
      problems.push(`Set ${String(c.set)} of exercise #${String(c.exercise)} would have both RIR and RPE; clear one with null.`)
    }
  }
  return problems
}

/** Every refusal, positions first; empty when the call may proceed. */
export function setEditProblems(session: Session, args: SetEditArgs): string[] {
  const problems = [...positionProblems(session, args), ...countProblems(session, args)]
  if (problems.length > 0) return [...new Set(problems)]
  return scaleProblems(session, args)
}

function keptSet(read: SetRead, change: SetChangeArgs | undefined, setIndex: number): ReplaceSetBody {
  return {
    id: read.id ?? '',
    setIndex,
    setType: change?.setType ?? read.setType ?? 'WORKING',
    reps: pick(change?.reps, read.reps),
    repsLabel: pick(change?.repsLabel, read.repsLabel),
    weightKg: pick(change?.weightKg, read.weightKg),
    perSide: change?.perSide ?? read.perSide ?? false,
    durationSeconds: pick(change?.durationSeconds, read.durationSeconds),
    distanceKm: pick(change?.distanceKm, read.distanceKm),
    rpm: pick(change?.rpm, read.rpm),
    rir: pick(change?.rir, read.rir),
    rpe: pick(change?.rpe, read.rpe),
    restSeconds: pick(change?.restSeconds, read.restSeconds),
    completed: change?.completed ?? read.completed ?? true,
    note: pick(change?.note, read.note),
  }
}

function addedSet(add: SetAddArgs, id: string, setIndex: number): AddedSetBody {
  const fields: Partial<SetAddArgs> = { ...add }
  delete fields.exercise
  if (fields.perSide === undefined) delete fields.perSide
  return { id, setIndex, ...fields }
}

function exerciseBody(e: ExerciseRead, n: number, args: SetEditArgs, newId: () => string): ReplaceExerciseBody {
  const removed = new Set((args.removeSets ?? []).filter((r) => r.exercise === n + 1).map((r) => r.set))
  const changes = new Map((args.changeSets ?? []).filter((c) => c.exercise === n + 1).map((c) => [c.set, c]))
  const kept = orderedSets(e).flatMap((read, i) => (removed.has(i + 1) ? [] : [{ read, change: changes.get(i + 1) }]))
  const sets: (ReplaceSetBody | AddedSetBody)[] = kept.map((k, i) => keptSet(k.read, k.change, i))
  for (const add of (args.addSets ?? []).filter((a) => a.exercise === n + 1)) sets.push(addedSet(add, newId(), sets.length))
  return {
    id: e.id ?? '',
    exerciseId: orNull(e.exerciseId),
    customName: orNull(e.customName),
    orderIndex: n,
    kind: orNull(e.kind),
    supersetGroup: orNull(e.supersetGroup),
    bodyweight: e.bodyweight ?? false, // never null: a null would make PUT re-seed it from the catalogue
    targetSets: orNull(e.targetSets),
    targetReps: orNull(e.targetReps),
    targetSetReps: orNull(e.targetSetReps),
    targetWeightKg: orNull(e.targetWeightKg),
    targetDurationSeconds: orNull(e.targetDurationSeconds),
    targetRestSeconds: orNull(e.targetRestSeconds),
    note: orNull(e.note),
    sets,
  }
}

export function composeSetEdit(input: { session: Session; args: SetEditArgs; newId: () => string; now: () => number }): ReplaceSessionBody {
  const { session, args, newId, now } = input
  return {
    performedOn: session.performedOn ?? '',
    placeId: orNull(session.placeId),
    status: session.status ?? 'DRAFT',
    startedAt: orNull(session.startedAt),
    completedAt: orNull(session.completedAt),
    durationSeconds: orNull(session.durationSeconds),
    perceivedEffort: orNull(session.perceivedEffort),
    note: orNull(session.note),
    clientUpdatedAt: new Date(now()).toISOString(),
    exercises: orderedExercises(session).map((e, n) => exerciseBody(e, n, args, newId)),
  }
}
