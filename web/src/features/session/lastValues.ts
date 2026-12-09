import type { MirroredRow } from '../../db/schema'
import type { EligibleSet } from './types'

type StoredSet = Record<string, unknown>
type StoredEntry = Record<string, unknown>

const asNumber = (value: unknown): number | null =>
  typeof value === 'number' && Number.isFinite(value) ? value : null

const asString = (value: unknown): string | null => (typeof value === 'string' ? value : null)

/**
 * The live non-warm-up sets of an exercise's **last completed** session, in `(orderIndex,
 * setIndex)` order — the same set the server's `/last-values` ranks over.
 *
 * The mirror stores each aggregate as the detail body `GET /{id}` returned, and that body carries
 * only live children, so there is no tombstone filtering to do here.
 */
export function eligibleSetsFor(sessions: MirroredRow[], exerciseId: string): EligibleSet[] {
  const candidates = sessions
    .filter((row) => row.data.status === 'COMPLETED')
    .filter((row) => entriesOf(row).some((entry) => entry.exerciseId === exerciseId))
    // performedOn descending, tie-broken by id descending — the order the history list uses, and
    // the order the server's own query uses.
    .sort((a, b) => {
      const byDate = String(b.data.performedOn).localeCompare(String(a.data.performedOn))
      return byDate !== 0 ? byDate : b.id.localeCompare(a.id)
    })

  const mostRecent = candidates[0]
  if (!mostRecent) return []

  return entriesOf(mostRecent)
    .filter((entry) => entry.exerciseId === exerciseId)
    // Every matching entry contributes, concatenated in order. An exercise logged twice in one
    // session is two entries, and taking only the first discards half of what was done.
    .sort((a, b) => (asNumber(a.orderIndex) ?? 0) - (asNumber(b.orderIndex) ?? 0))
    .flatMap((entry) =>
      setsOf(entry)
        .filter((set) => set.setType !== 'WARMUP')
        .sort((a, b) => (asNumber(a.setIndex) ?? 0) - (asNumber(b.setIndex) ?? 0)),
    )
    .map((set) => ({
      reps: asNumber(set.reps),
      repsLabel: asString(set.repsLabel),
      weightKg: asNumber(set.weightKg),
      perSide: set.perSide === true,
      restSeconds: asNumber(set.restSeconds),
    }))
}

/** One entry per requested id, `[]` where there is no history, so callers never branch on absent. */
export function lastValuesByExercise(
  sessions: MirroredRow[],
  exerciseIds: string[],
): Map<string, EligibleSet[]> {
  return new Map(exerciseIds.map((id) => [id, eligibleSetsFor(sessions, id)]))
}

function entriesOf(row: MirroredRow): StoredEntry[] {
  return Array.isArray(row.data.exercises) ? (row.data.exercises as StoredEntry[]) : []
}

function setsOf(entry: StoredEntry): StoredSet[] {
  return Array.isArray(entry.sets) ? (entry.sets as StoredSet[]) : []
}
