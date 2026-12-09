import type { MirroredRow } from '../../db/schema'
import { clearDangling } from '../../lib/supersets'
import { uuidv7 } from '../../lib/uuidv7'
import { composeEntry, type SessionRowData } from './fromSession'
import type { RoutineDraft, RoutineExerciseDraft } from './writes'
import { resizeSets } from './perSet'

/**
 * B2 (sub-project 50): write a completed session's structure back into the routine it came from.
 *
 * The session decides which exercises, their order, supersets and how many working sets. The
 * routine keeps its plan fields (reps, times, rest, starting weight, note, kind, bodyweight),
 * because `targetReps` and `targetDurationSeconds` select the progression rule (`progression/
 * rules.ts`): rewriting them from what was performed would change what the app prescribes next
 * time. Exercises the routine did not have take `composeEntry`, the derivation the shared
 * contract fixture guards. This merge has no server twin (design 2026-10-17 §2.4).
 */

export type EntryChange = { added: true } | { added: false; setsFrom: number; setsTo: number }

export type RoutineUpdate = {
  draft: RoutineDraft
  /** Keyed by draft entry id; an entry with no key is kept as it was. */
  changes: Record<string, EntryChange>
  /** Routine entries the session no longer has, in routine order. */
  removed: RoutineExerciseDraft[]
  unchanged: boolean
  empty: boolean
}

type Entry = Record<string, unknown>

const entriesOf = (data: Entry): Entry[] =>
  [...((data.exercises as Entry[] | undefined) ?? [])].sort(
    (a, b) => (a.orderIndex as number) - (b.orderIndex as number))

const keyOf = (entry: Entry): string =>
  entry.exerciseId != null ? `id:${entry.exerciseId as string}` : `custom:${entry.customName as string}`

const workingSets = (entry: Entry): number =>
  ((entry.sets as Entry[] | undefined) ?? []).filter((set) => set.setType !== 'WARMUP').length

const OPTIONAL_FIELDS = ['customName', 'kind', 'bodyweight', 'targetSets', 'targetReps', 'targetDurationSeconds',
  'targetRestSeconds', 'targetWeightKg', 'targetSetReps', 'targetSetWeightsKg', 'note'] as const

/** The routine entry's own fields, picked rather than spread: an absent key stays absent. */
function pickRoutineEntry(entry: Entry): RoutineExerciseDraft {
  const picked: Entry = {
    id: entry.id,
    exerciseId: entry.exerciseId ?? null,
    orderIndex: entry.orderIndex,
    supersetGroup: entry.supersetGroup ?? null,
  }
  for (const field of OPTIONAL_FIELDS) {
    if (entry[field] != null) picked[field] = entry[field]
  }
  return picked as RoutineExerciseDraft
}

function keptEntry(routineEntry: Entry, sessionEntry: Entry): RoutineExerciseDraft {
  let kept = pickRoutineEntry(routineEntry)
  kept.supersetGroup = (sessionEntry.supersetGroup as string | undefined) ?? null
  const count = workingSets(sessionEntry)
  // No routine count means composition already takes it from history; zero says nothing about it.
  if (kept.targetSets != null && count > 0) kept = resizeSets(kept, count)
  return kept
}

function routineFields(routine: Entry): Omit<RoutineDraft, 'exercises'> {
  const fields: Omit<RoutineDraft, 'exercises'> = { name: routine.name as string }
  if (routine.description != null) fields.description = routine.description as string
  if (routine.placeId != null) fields.placeId = routine.placeId as string
  if (routine.archived != null) fields.archived = routine.archived as boolean
  return fields
}

/** Each entry's superset as the id of its group's first entry: a relinked pair under a new key is the same shape. */
function groupShape(entries: RoutineExerciseDraft[]): (string | null)[] {
  return entries.reduce<(string | null)[]>((shape, entry, index) => {
    const previous = entries[index - 1]
    shape.push(entry.supersetGroup == null ? null
      : previous?.supersetGroup === entry.supersetGroup ? shape[index - 1]! : entry.id)
    return shape
  }, [])
}

const dense =<T extends { orderIndex: number }>(entries: T[]): T[] =>
  entries.map((entry, orderIndex) => ({ ...entry, orderIndex }))

export function planRoutineUpdate(routine: Entry, session: SessionRowData, mintId: () => string = uuidv7): RoutineUpdate {
  const routineEntries = entriesOf(routine)
  const unmatched = new Map<string, Entry[]>()
  for (const entry of routineEntries) {
    const key = keyOf(entry)
    unmatched.set(key, [...(unmatched.get(key) ?? []), entry])
  }

  const changes: Record<string, EntryChange> = {}
  const merged = entriesOf(session).map((sessionEntry) => {
    const match = unmatched.get(keyOf(sessionEntry))?.shift()
    if (match == null) {
      const id = mintId()
      changes[id] = { added: true }
      return { ...composeEntry(sessionEntry), id }
    }
    const kept = keptEntry(match, sessionEntry)
    const before = match.targetSets as number | undefined
    if (before != null && kept.targetSets !== before) changes[kept.id] = { added: false, setsFrom: before, setsTo: kept.targetSets! }
    return kept
  })

  const exercises = clearDangling(dense(merged))
  const kept = new Set(exercises.map((entry) => entry.id))
  const removed = routineEntries.filter((entry) => !kept.has(entry.id as string)).map(pickRoutineEntry)
  const original = clearDangling(dense(routineEntries.map(pickRoutineEntry)))
  const before = groupShape(original)
  const after = groupShape(exercises)
  const unchanged = removed.length === 0 && Object.keys(changes).length === 0 && exercises.length === original.length &&
    exercises.every((entry, index) => entry.id === original[index]!.id && after[index] === before[index])

  return { draft: { ...routineFields(routine), exercises }, changes, removed, unchanged, empty: exercises.length === 0 }
}

/** Whether the routine's last change came after the session started; raw clocks, as the warning does not block. */
export function routineChangedSince(routine: Pick<MirroredRow, 'updatedAt' | 'clientUpdatedAt'>, session: SessionRowData): boolean {
  const started = (session.startedAt ?? session.completedAt) as string | undefined
  if (started == null) return false
  const changed = Math.max(Date.parse(routine.updatedAt), Date.parse(routine.clientUpdatedAt ?? routine.updatedAt))
  return changed > Date.parse(started)
}
