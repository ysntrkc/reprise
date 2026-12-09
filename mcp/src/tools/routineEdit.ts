import type { components } from '../api/types.js'
import { orderedExercises } from '../format/sessions.js'
import { orNull, pick } from './setEdit.js'
import { isKept, type KeptRoutineEntryArgs, type NewRoutineEntryArgs, type RoutineEntryArgs, type RoutineKind, type RoutineUpdateArgs } from './routineSchemas.js'

type Schemas = components['schemas']
type Routine = Schemas['RoutineDetailResponse']
type Entry = Schemas['RoutineExerciseResponse']

export interface ReplaceEntryBody {
  id: string
  exerciseId: string | null
  customName?: string | null
  orderIndex: number
  kind?: RoutineKind | null
  bodyweight?: boolean | null
  supersetGroup: string | null
  targetSets: number | null
  targetReps: string | null
  targetRestSeconds: number | null
  targetDurationSeconds: number | null
  targetWeightKg: number | null
  targetSetReps?: string[] | null
  targetSetWeightsKg?: (number | null)[] | null
  note: string | null
}

export interface ReplaceRoutineBody {
  name: string
  description: string | null
  placeId: string | null
  archived: boolean
  clientUpdatedAt: string
  exercises: ReplaceEntryBody[]
  perSetTargets?: boolean
}

export interface ComposeInput {
  routine: Routine
  args: RoutineUpdateArgs
  /** One id per new entry in `args.exercises`, in order. */
  newExerciseIds: readonly string[]
  /** `undefined` means "not changing". */
  placeId: string | null | undefined
  newId: () => string
  now: () => number
}

const listed = (ns: readonly number[]) => ns.join(', ')

/**
 * The accounting rule (spec §4.2): an entry leaves only by being named in removeExercises, so
 * every current position must be claimed exactly once. Returns the refusal text, or undefined.
 */
export function accountingProblem(
  count: number,
  exercises: readonly RoutineEntryArgs[] | undefined,
  remove: readonly number[] | undefined,
): string | undefined {
  if (exercises == null) return remove?.length ? 'To remove entries, give the full exercises list too. Nothing was sent.' : undefined
  const claims = new Map<number, number>()
  for (const n of [...exercises.filter(isKept).map((e) => e.from), ...(remove ?? [])]) claims.set(n, (claims.get(n) ?? 0) + 1)
  const missing = Array.from({ length: count }, (_, i) => i + 1).filter((n) => !claims.has(n))
  const twice = [...claims].filter(([n, c]) => c > 1 && n <= count).map(([n]) => n)
  const absent = [...claims.keys()].filter((n) => n > count)
  const problems = [
    absent.length ? `Positions ${listed(absent)} do not exist (the routine has ${String(count)} entries).` : undefined,
    twice.length ? `Positions ${listed(twice)} are named more than once across exercises and removeExercises.` : undefined,
    missing.length ? `Positions ${listed(missing)} are not accounted for: keep each with {from: n} or list it in removeExercises.` : undefined,
  ].filter((p): p is string => p !== undefined)
  return problems.length ? `${problems.join(' ')} Nothing was sent.` : undefined
}

export interface PerSetTargets {
  targetSets: number | null
  targetReps: string | null
  targetSetReps: string[] | null
  targetWeightKg: number | null
  targetSetWeightsKg: (number | null)[] | null
}

const allEqual = (items: readonly unknown[]) => items.every((x) => x === items[0])

/** R12: an array whose elements all agree is sent as its scalar, so progression stays on. */
export function collapsePerSet(t: PerSetTargets): PerSetTargets {
  const out = { ...t }
  const fits = (items: readonly unknown[]) => out.targetSets == null || out.targetSets === items.length
  if (out.targetSetReps != null && fits(out.targetSetReps) && allEqual(out.targetSetReps)) {
    out.targetReps = out.targetSetReps[0] ?? null
    out.targetSetReps = null
  }
  if (out.targetSetWeightsKg != null && fits(out.targetSetWeightsKg) && allEqual(out.targetSetWeightsKg)) {
    out.targetWeightKg = out.targetSetWeightsKg[0] ?? null
    out.targetSetWeightsKg = null
  }
  return out
}

/** A new entry's targets: targetSets defaults to an array's length, then equal arrays collapse. */
export function newPerSetTargets(e: NewRoutineEntryArgs): PerSetTargets {
  return collapsePerSet({
    targetSets: e.targetSets ?? e.targetSetReps?.length ?? e.targetSetWeightsKg?.length ?? null,
    targetReps: e.targetReps ?? null,
    targetSetReps: e.targetSetReps ? [...e.targetSetReps] : null,
    targetWeightKg: e.targetWeightKg ?? null,
    targetSetWeightsKg: e.targetSetWeightsKg ? [...e.targetSetWeightsKg] : null,
  })
}

function keptBody(read: Entry, e: Partial<KeptRoutineEntryArgs>, index: number): ReplaceEntryBody {
  const targetSets = pick(e.targetSets, read.targetSets)

  let targetReps: string | null
  let targetSetReps: string[] | null
  if (e.targetSetReps !== undefined) {
    if (e.targetSetReps === null) {
      targetSetReps = null
      targetReps = pick(e.targetReps, read.targetReps)
    } else {
      targetSetReps = [...e.targetSetReps]
      targetReps = null
    }
  } else if (e.targetReps !== undefined) {
    targetReps = e.targetReps
    targetSetReps = null
  } else {
    targetReps = orNull(read.targetReps)
    targetSetReps = orNull(read.targetSetReps)
  }

  let targetWeightKg: number | null
  let targetSetWeightsKg: (number | null)[] | null
  if (e.targetSetWeightsKg !== undefined) {
    if (e.targetSetWeightsKg === null) {
      targetSetWeightsKg = null
      targetWeightKg = pick(e.targetWeightKg, read.targetWeightKg)
    } else {
      targetSetWeightsKg = [...e.targetSetWeightsKg]
      targetWeightKg = null
    }
  } else if (e.targetWeightKg !== undefined) {
    targetWeightKg = e.targetWeightKg
    targetSetWeightsKg = null
  } else {
    targetWeightKg = pick(e.targetWeightKg, read.targetWeightKg)
    targetSetWeightsKg = orNull(read.targetSetWeightsKg)
  }

  return {
    id: read.id ?? '',
    exerciseId: orNull(read.exerciseId),
    customName: orNull(read.customName),
    orderIndex: index,
    kind: e.kind ?? orNull(read.kind),
    // never null: a null would make PUT re-seed it from the catalogue
    bodyweight: e.bodyweight ?? read.bodyweight ?? false,
    supersetGroup: orNull(read.supersetGroup),
    ...collapsePerSet({ targetSets, targetReps, targetSetReps, targetWeightKg, targetSetWeightsKg }),
    targetRestSeconds: pick(e.targetRestSeconds, read.targetRestSeconds),
    targetDurationSeconds: pick(e.targetDurationSeconds, read.targetDurationSeconds),
    note: pick(e.note, read.note),
  }
}

function newBody(e: NewRoutineEntryArgs, exerciseId: string, id: string, index: number): ReplaceEntryBody {
  return {
    id,
    exerciseId,
    orderIndex: index,
    supersetGroup: null,
    // omitted, not null: the server takes kind and bodyweight from the catalogue
    kind: e.kind,
    bodyweight: e.bodyweight,
    ...newPerSetTargets(e),
    targetRestSeconds: e.targetRestSeconds ?? null,
    targetDurationSeconds: e.targetDurationSeconds ?? null,
    note: e.note ?? null,
  }
}

/** The final entry list as args: the caller's, or every current position kept in order. */
function finalList(args: RoutineUpdateArgs, count: number): RoutineEntryArgs[] {
  return args.exercises ?? Array.from({ length: count }, (_, i) => ({ from: i + 1 }))
}

/** Per final entry, its original 1-based position, or undefined for a new one. */
export function composeOrigins(args: RoutineUpdateArgs, count: number): (number | undefined)[] {
  return finalList(args, count).map((e) => (isKept(e) ? e.from : undefined))
}

export function composeReplace(input: ComposeInput): ReplaceRoutineBody {
  const { routine, args } = input
  // The routine's entries in stored order; a position is index + 1 (spec §4.1).
  const originals = orderedExercises(routine)
  let nextNew = 0
  const exercises = finalList(args, originals.length).map((e, index) => {
    if (!isKept(e)) return newBody(e, input.newExerciseIds[nextNew++] ?? '', input.newId(), index)
    const read = originals[e.from - 1]
    if (read === undefined) throw new Error(`Position ${String(e.from)} does not exist.`)
    return keptBody(read, e, index)
  })
  return {
    name: args.name ?? routine.name ?? '',
    description: pick(args.description, routine.description),
    placeId: input.placeId === undefined ? orNull(routine.placeId) : input.placeId,
    archived: args.archived ?? routine.archived ?? false,
    clientUpdatedAt: new Date(input.now()).toISOString(),
    exercises,
    perSetTargets: true,
  }
}

/**
 * Shape check on the composed/merged routine entries in create and update.
 * Per R13: STRENGTH only, and each array's length equal to targetSets.
 * Returns the refusal text, or undefined.
 */
export function perSetShapeProblem(
  entries: readonly Pick<Partial<ReplaceEntryBody>, 'kind' | 'targetSets' | 'targetSetReps' | 'targetSetWeightsKg'>[],
  positions: readonly (number | undefined)[] = [],
): string | undefined {
  for (let i = 0; i < entries.length; i++) {
    const e = entries[i]!
    const pos = positions[i] ?? i + 1
    const repsLen = e.targetSetReps?.length ?? 0
    const weightsLen = e.targetSetWeightsKg?.length ?? 0
    if (repsLen === 0 && weightsLen === 0) continue

    if (e.kind != null && e.kind !== 'STRENGTH') {
      return `Exercise ${String(pos)} has per-set targets; clear targetSetReps and targetSetWeightsKg to change kind to ${e.kind}.`
    }

    if (repsLen > 0 && e.targetSets !== repsLen) {
      return `Exercise ${String(pos)} has ${String(repsLen)} per-set reps but targetSets ${String(e.targetSets)}: send targetSetReps with ${String(e.targetSets)} values, or targetReps to make every set the same.`
    }

    if (weightsLen > 0 && e.targetSets !== weightsLen) {
      return `Exercise ${String(pos)} has ${String(weightsLen)} per-set weights but targetSets ${String(e.targetSets)}: send targetSetWeightsKg with ${String(e.targetSets)} values, or targetWeightKg to make every set the same.`
    }
  }
  return undefined
}

/**
 * 1-based final positions whose superset group no adjacent entry shares. Mirrors the server's
 * SupersetGroups.clearDangling for disclosure only; the server's rule is authoritative.
 */
export function danglingSupersets(entries: readonly ReplaceEntryBody[]): number[] {
  const out: number[] = []
  entries.forEach((e, i) => {
    const g = e.supersetGroup
    if (g != null && entries[i - 1]?.supersetGroup !== g && entries[i + 1]?.supersetGroup !== g) out.push(i + 1)
  })
  return out
}
