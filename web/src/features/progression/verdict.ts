import type { HistoryEntry } from './history'
import type { Verdict } from './types'

export function judge(rule: 'LINEAR' | 'DOUBLE' | 'TIME', entry: HistoryEntry): Verdict {
  const target = rule === 'TIME' ? entry.targetDurationSeconds : entry.targetReps
  if (target == null) return { kind: 'UNJUDGED' }
  const sets = entry.countedSets
  if (sets.length === 0) return { kind: 'MISS', cause: { type: 'ZERO_SETS' } }
  const uncompleted = sets.findIndex((set) => !set.completed)
  if (uncompleted >= 0) return { kind: 'MISS', cause: { type: 'UNCOMPLETED', setNumber: uncompleted + 1 } }
  if (entry.targetSets != null && sets.length < entry.targetSets) {
    return { kind: 'MISS', cause: { type: 'SHORT_SETS', completed: sets.length, target: entry.targetSets } }
  }
  const below = sets.findIndex((set) => {
    const value = rule === 'TIME' ? set.durationSeconds : set.reps
    return value == null || value < target
  })
  if (below >= 0) {
    const set = sets[below]!
    return rule === 'TIME'
      ? { kind: 'MISS', cause: { type: 'DURATION_BELOW', setNumber: below + 1, seconds: set.durationSeconds, target } }
      : { kind: 'MISS', cause: { type: 'REPS_BELOW', setNumber: below + 1, reps: set.reps, target } }
  }
  return { kind: 'HIT' }
}

export function judgePyramid(entry: HistoryEntry): Verdict {
  const target = entry.targetSetReps
  if (target == null) return { kind: 'UNJUDGED' }
  const sets = entry.countedSets
  if (sets.length === 0) return { kind: 'MISS', cause: { type: 'ZERO_SETS' } }
  const uncompleted = sets.slice(0, target.length).findIndex((set) => !set.completed)
  if (uncompleted >= 0) return { kind: 'MISS', cause: { type: 'UNCOMPLETED', setNumber: uncompleted + 1 } }
  if (sets.length < target.length) {
    return { kind: 'MISS', cause: { type: 'SHORT_SETS', completed: sets.length, target: target.length } }
  }
  const below = target.findIndex((reps, index) => {
    const actual = sets[index]?.reps
    return actual == null || actual < reps
  })
  if (below >= 0) {
    const set = sets[below]!
    return { kind: 'MISS', cause: { type: 'REPS_BELOW', setNumber: below + 1, reps: set.reps, target: target[below]! } }
  }
  return { kind: 'HIT' }
}
