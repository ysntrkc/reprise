import type { SessionDraft, SetDraft } from './types'

export type RecordType = 'MAX_WEIGHT' | 'MAX_VOLUME' | 'MAX_REPS' | 'EST_1RM' | 'MAX_DURATION' | 'MAX_DISTANCE'
export type RecordHit = { type: RecordType; value: number }
export type RecordBest = RecordHit & { previous: number }
export type PoolSet = { set: SetDraft; exerciseId: string; fromEarlierSession: boolean }

export function estimatedOneRepMax(weightKg: number, reps: number): number | null {
  if (reps < 1 || reps > 12) return null
  // Match the server's ten-decimal factor before its final HALF_UP rounding.
  const factor = 1 + Math.round(reps / 30 * 1e10) / 1e10
  const value = reps === 1 ? weightKg : weightKg * factor
  return Math.sign(value) * Math.round(Math.abs(value) * 100 * (1 + Number.EPSILON)) / 100
}

function values(set: SetDraft): RecordHit[] {
  if (!set.completed || set.setType === 'WARMUP') return []
  const hits: RecordHit[] = []
  if (set.weightKg != null) hits.push({ type: 'MAX_WEIGHT', value: set.weightKg })
  if (set.reps != null) hits.push({ type: 'MAX_REPS', value: set.reps })
  if (set.weightKg != null && set.reps != null) {
    const estimate = estimatedOneRepMax(set.weightKg, set.reps)
    if (estimate != null) hits.push({ type: 'EST_1RM', value: estimate })
  }
  if (set.durationSeconds != null) hits.push({ type: 'MAX_DURATION', value: set.durationSeconds })
  if (set.distanceKm != null) hits.push({ type: 'MAX_DISTANCE', value: set.distanceKm })
  return hits
}

export function recordsForSet(set: SetDraft, exerciseId: string, earlier: PoolSet[]): RecordBest[] {
  const pool = earlier.filter((p) => p.exerciseId === exerciseId)
    .flatMap((p) => values(p.set).map((hit) => ({ ...hit, fromEarlierSession: p.fromEarlierSession })))
  return values(set).flatMap((hit) => {
    const sameType = pool.filter((p) => p.type === hit.type)
    if (!sameType.some((p) => p.fromEarlierSession) || !sameType.every((p) => hit.value > p.value)) return []
    return [{ ...hit, previous: Math.max(...sameType.map((p) => p.value)) }]
  })
}

export function exerciseSets(session: SessionDraft, exerciseId: string): SetDraft[] {
  return [...session.exercises].sort((a, b) => a.orderIndex - b.orderIndex)
    .filter((e) => e.exerciseId === exerciseId)
    .flatMap((e) => [...e.sets].sort((a, b) => a.setIndex - b.setIndex))
}

export function sessionStart(session: SessionDraft): number {
  return Date.parse(session.startedAt ?? session.performedOn)
}

/** setIndex is the position across all entries for this exercise, in exercise and set order. */
export function poolFor(sessions: SessionDraft[], current: SessionDraft, exerciseId: string, setIndex: number): PoolSet[] {
  return [
    ...sessions.filter((s) => s.status === 'COMPLETED' && sessionStart(s) < sessionStart(current))
      .flatMap((s) => exerciseSets(s, exerciseId).map((set) => ({ exerciseId, set, fromEarlierSession: true }))),
    ...exerciseSets(current, exerciseId).slice(0, setIndex).map((set) => ({ exerciseId, set, fromEarlierSession: false })),
  ].filter((p) => p.set.completed && p.set.setType !== 'WARMUP')
}
