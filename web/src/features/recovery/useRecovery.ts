import { useLiveQuery } from 'dexie-react-hooks'
import { useEffect, useReducer } from 'react'
import { db, SYNC_META_KEY, type MirroredRow } from '../../db/schema'
import { computeRecovery, type Recovery } from './recovery'

const MINUTE_MS = 60_000

export type RecoveryState =
  | { status: 'LOADING' }
  | { status: 'READY'; recovery: Recovery; lastPulledAt: string | null }

/** Every exercise id a mirrored session logs, deleted rows included: `computeRecovery` skips those. */
function loggedExerciseIds(sessions: readonly MirroredRow[]): string[] {
  const ids = new Set<string>()
  for (const session of sessions) {
    const entries = session.data.exercises
    if (!Array.isArray(entries)) continue
    for (const entry of entries) {
      const id = (entry as { exerciseId?: unknown } | null)?.exerciseId
      if (typeof id === 'string') ids.add(id)
    }
  }
  return [...ids]
}

/**
 * Read the local mirror only, including retired exercises that still describe historical sets.
 * A minute tick re-reads the clock, so an open screen ages without a write, as Android's does.
 *
 * Only the exercises the sessions log are read, by key. Reading the whole catalogue made this
 * query re-run on every catalogue chunk a first pull writes, and each re-run's read held the pull's
 * write transactions back long enough to delay the pull itself.
 */
export function useRecovery(now: () => Date = () => new Date()): RecoveryState {
  const [, tick] = useReducer((count: number) => count + 1, 0)
  useEffect(() => {
    const timer = setInterval(tick, MINUTE_MS)
    return () => clearInterval(timer)
  }, [])
  const snapshot = useLiveQuery(async () => {
    const [sessions, meta] = await Promise.all([db.workoutSessions.toArray(), db.meta.get(SYNC_META_KEY)])
    const ids = loggedExerciseIds(sessions)
    const exercises = ids.length === 0 ? [] : await db.exercises.bulkGet(ids)
    return [sessions, exercises.filter((row) => row !== undefined), meta] as const
  }, [])
  if (snapshot === undefined) return { status: 'LOADING' }
  const [sessions, exercises, meta] = snapshot
  return {
    status: 'READY',
    recovery: computeRecovery(sessions, new Map(exercises.map((exercise) => [exercise.id, exercise])), now()),
    lastPulledAt: meta?.lastPulledAt ?? null,
  }
}
