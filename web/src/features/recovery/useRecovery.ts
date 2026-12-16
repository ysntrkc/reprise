import { useLiveQuery } from 'dexie-react-hooks'
import { db, SYNC_META_KEY } from '../../db/schema'
import { computeRecovery, type Recovery } from './recovery'

export type RecoveryState =
  | { status: 'LOADING' }
  | { status: 'READY'; recovery: Recovery; lastPulledAt: string | null }

/** Read the local mirror only, including retired exercises that still describe historical sets. */
export function useRecovery(now: () => Date = () => new Date()): RecoveryState {
  const snapshot = useLiveQuery(() => db.transaction('r', db.workoutSessions, db.exercises, db.meta, () => Promise.all([
    db.workoutSessions.toArray(), db.exercises.toArray(), db.meta.get(SYNC_META_KEY),
  ])), [])
  if (snapshot === undefined) return { status: 'LOADING' }
  const [sessions, exercises, meta] = snapshot
  return {
    status: 'READY',
    recovery: computeRecovery(sessions, new Map(exercises.map((exercise) => [exercise.id, exercise])), now()),
    lastPulledAt: meta?.lastPulledAt ?? null,
  }
}
