import { useLiveQuery } from 'dexie-react-hooks'
import { db, SYNC_META_KEY } from '../../db/schema'
import { todayIn } from '../stats/dates'
import { computeBalance, type Balance, type BalanceWindow } from './balance'

export type BalanceState =
  | { status: 'LOADING' }
  | { status: 'READY'; balance: Balance; lastPulledAt: string | null }

/** The only Dexie-touching module of the balance feature: mirrored rows in, a balance out. */
export function useBalance(span: BalanceWindow, now: () => Date = () => new Date()): BalanceState {
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const exercises = useLiveQuery(() => db.exercises.toArray(), [])
  const meta = useLiveQuery(() => db.meta.get(SYNC_META_KEY).then((m) => m ?? null), [])
  if (sessions === undefined || exercises === undefined || meta === undefined) return { status: 'LOADING' }
  const byId = new Map(exercises.map((exercise) => [exercise.id, exercise]))
  return {
    status: 'READY',
    balance: computeBalance(sessions, byId, todayIn(now()), span),
    lastPulledAt: meta?.lastPulledAt ?? null,
  }
}
