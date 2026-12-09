import type { HistoryEntry } from '../session/history'
import type { LoggingKind, SetDraft } from '../session/types'
import { formatWeight, toDisplay, type WeightUnit } from '../units/units'

const newestFirst = (entries: HistoryEntry[]) =>
  [...entries].sort((a, b) => b.draft.performedOn.localeCompare(a.draft.performedOn) || b.id.localeCompare(a.id))

/** The last `limit` distinct catalogue exercises across mirrored sessions, newest first. */
export function recentExerciseIds(entries: HistoryEntry[], limit: number): string[] {
  const ids = new Set<string>()
  for (const { draft } of newestFirst(entries)) {
    for (const exercise of [...draft.exercises].sort((a, b) => a.orderIndex - b.orderIndex)) {
      if (exercise.exerciseId != null) ids.add(exercise.exerciseId)
    }
  }
  return [...ids].slice(0, limit)
}

export type ExerciseUsage = {
  /** Newest first. */
  ids: string[]
  /** `performedOn` of the newest session containing the exercise. */
  lastDone: ReadonlyMap<string, string>
  /** Sessions containing the exercise, each counted once. */
  sessions: ReadonlyMap<string, number>
}

/** Catalogue exercises the user has logged: newest first, when last, and in how many sessions. */
export function exerciseUsage(entries: HistoryEntry[]): ExerciseUsage {
  const ids = recentExerciseIds(entries, Infinity)
  const lastDone = new Map<string, string>()
  const sessions = new Map<string, number>()
  for (const { draft } of entries) {
    for (const id of new Set(draft.exercises.map((exercise) => exercise.exerciseId))) {
      if (id == null) continue
      sessions.set(id, (sessions.get(id) ?? 0) + 1)
      const seen = lastDone.get(id)
      if (seen === undefined || draft.performedOn > seen) lastDone.set(id, draft.performedOn)
    }
  }
  return { ids, lastDone, sessions }
}

export type LastTime = { performedOn: string; placeId: string | null; sets: (SetDraft & { kind: LoggingKind })[] }

/** "80 kg × 5", or the compact "80×5" for a line with no room; timed and cardio sets show their time. */
export function setLabel(set: LastTime['sets'][number], unit: WeightUnit, compact = false): string {
  if (set.kind !== 'STRENGTH') return set.durationSeconds != null ? `${set.durationSeconds} s` : '—'
  const reps = set.reps ?? set.repsLabel ?? '—'
  if (compact) return `${set.weightKg != null ? toDisplay(set.weightKg, unit) : 'BW'}×${reps}`
  return `${set.weightKg != null ? formatWeight(set.weightKg, unit) : 'BW'} × ${reps}`
}

/** The done, non-warm-up sets of the newest completed session that contains the exercise. */
export function lastTimeFor(entries: HistoryEntry[], exerciseId: string): LastTime | null {
  for (const { draft } of newestFirst(entries)) {
    if (draft.status !== 'COMPLETED') continue
    const matching = draft.exercises.filter((exercise) => exercise.exerciseId === exerciseId)
    if (matching.length === 0) continue
    const sets = matching
      .sort((a, b) => a.orderIndex - b.orderIndex)
      .flatMap((exercise) =>
        [...exercise.sets].sort((a, b) => a.setIndex - b.setIndex).map((set) => ({ ...set, kind: exercise.kind })))
      .filter((set) => set.completed && set.setType !== 'WARMUP')
    return { performedOn: draft.performedOn, placeId: draft.placeId, sets }
  }
  return null
}
