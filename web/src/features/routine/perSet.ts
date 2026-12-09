export type PerSetEntry = {
  targetSets?: number
  targetReps?: string
  targetSetReps?: string[]
  targetWeightKg?: number
  targetSetWeightsKg?: (number | null)[]
}

export function repsForSet(entry: PerSetEntry, index: number): string | undefined {
  return entry.targetSetReps != null ? entry.targetSetReps[index] : entry.targetReps
}

export function startingWeightForSet(entry: PerSetEntry, index: number): number | null | undefined {
  return entry.targetSetWeightsKg != null ? entry.targetSetWeightsKg[index] : entry.targetWeightKg
}

export function entryFigure(entry: Pick<PerSetEntry, 'targetSets' | 'targetReps' | 'targetSetReps'>): string {
  if (entry.targetSetReps != null) return entry.targetSetReps.join(' / ').replace(/-/g, '–')
  const sets = entry.targetSets != null && entry.targetSets > 0 ? entry.targetSets : null
  if (entry.targetReps) return `${sets ?? '—'} × ${entry.targetReps.replace(/-/g, '–')}`
  return sets == null ? '—' : `${sets} ${sets === 1 ? 'set' : 'sets'}`
}

function resized<T>(values: T[], count: number): T[] {
  return Array.from({ length: count }, (_unused, index) => values[Math.min(index, values.length - 1)]!)
}

export function resizeSets<T extends PerSetEntry>(entry: T, count: number): T {
  if (count <= 0) return { ...entry }
  const next = { ...entry, targetSets: count }
  if (entry.targetSetReps != null) {
    const reps = resized(entry.targetSetReps, count)
    if (reps.every((value) => value === reps[0])) {
      next.targetReps = reps[0]
      delete next.targetSetReps
    } else {
      next.targetSetReps = reps
      delete next.targetReps
    }
  }
  if (entry.targetSetWeightsKg != null) {
    const weights = resized(entry.targetSetWeightsKg, count)
    if (weights.every((value) => value === weights[0])) {
      if (weights[0] == null) delete next.targetWeightKg
      else next.targetWeightKg = weights[0]
      delete next.targetSetWeightsKg
    } else {
      next.targetSetWeightsKg = weights
      delete next.targetWeightKg
    }
  }
  return next
}
