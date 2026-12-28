import { useLiveQuery } from 'dexie-react-hooks'
import { useEffect, useReducer } from 'react'
import { db } from '../../db/schema'
import { todayIn } from '../stats/dates'
import { strengthAfterBreak, type StrengthAfterBreak } from './retention'

const MINUTE_MS = 60_000
const NONE: StrengthAfterBreak = { kind: 'NONE' }

/**
 * The mirror's answer for one exercise, on the device's local day. A minute tick re-reads the
 * clock, so a page left open past midnight moves to the next day without a write.
 */
export function useStrengthAfterBreak(exerciseId: string | null, now: () => Date = () => new Date()): StrengthAfterBreak {
  const [, tick] = useReducer((count: number) => count + 1, 0)
  useEffect(() => {
    const timer = setInterval(tick, MINUTE_MS)
    return () => clearInterval(timer)
  }, [])
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  if (exerciseId === null || sessions === undefined) return NONE
  return strengthAfterBreak(sessions, exerciseId, todayIn(now()))
}
