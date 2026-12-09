import { resizeSets, type PerSetEntry } from './perSet'

/** The editor's rows for one lift: reps as typed (empty = none), starting weights in kg (null = none). */
export type SetRows = { reps: string[]; weights: (number | null)[] }

const MAX_ROWS = 100

export function rowsOf(entry: PerSetEntry): SetRows {
  const stored = entry.targetSets
  const count = entry.targetSetReps?.length ?? entry.targetSetWeightsKg?.length
    ?? (stored != null && Number.isInteger(stored) && stored > 0 ? Math.min(stored, MAX_ROWS) : 1)
  const weight = typeof entry.targetWeightKg === 'number' && Number.isFinite(entry.targetWeightKg) ? entry.targetWeightKg : null
  return {
    reps: entry.targetSetReps ?? Array<string>(count).fill(entry.targetReps ?? ''),
    weights: entry.targetSetWeightsKg ?? Array<number | null>(count).fill(weight),
  }
}

/** Fill-down at commit (spec A3): a value committed while every other row is empty fills them all. */
export function commitCell<T>(column: T[], index: number, value: T, isEmpty: (value: T) => boolean): T[] {
  const othersEmpty = column.every((current, position) => position === index || isEmpty(current))
  return column.map((current, position) => (position === index || (othersEmpty && !isEmpty(value)) ? value : current))
}

/**
 * The entry the rows describe, normalised like a save (R3: equal rows are the uniform form). A legacy
 * entry with no count keeps none until the rows' count itself is edited (A7).
 */
export function entryFromRows<T extends PerSetEntry>(entry: T, rows: SetRows, countEdited: boolean): T {
  const next = resizeSets({ ...entry, targetSetReps: rows.reps, targetSetWeightsKg: rows.weights }, rows.reps.length)
  if (!countEdited && next.targetSetReps == null && next.targetSetWeightsKg == null) next.targetSets = entry.targetSets
  return next
}

/** The 1-based set that has no reps while another set has some, or null. */
export function missingRepsSet(entry: Pick<PerSetEntry, 'targetSetReps'>): number | null {
  const index = entry.targetSetReps?.findIndex((value) => value.trim() === '') ?? -1
  return index < 0 ? null : index + 1
}
