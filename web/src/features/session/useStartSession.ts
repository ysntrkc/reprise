import { useMemo, useState } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../db/schema'
import { useCorrectedClock } from '../../lib/clock'
import * as start from './start'
import { useWeightUnit } from '../units/UnitProvider'

export function useStartSession() {
  const sessions = useLiveQuery(() => db.workoutSessions.toArray(), [])
  const places = useLiveQuery(() => db.places.toArray(), [])
  const exercises = useLiveQuery(() => db.exercises.toArray(), [])
  const now = useCorrectedClock()
  const unit = useWeightUnit()
  const [pending, setPending] = useState<{ id: string; name: string; finish: (value: string | null) => void } | null>(null)
  const [error, setError] = useState<string | null>(null)
  const ready = sessions !== undefined && places !== undefined && exercises !== undefined
  const mirrors = useMemo(() => ready ? { sessions, places, exercises, unit } : undefined, [ready, sessions, places, exercises, unit])
  const attempt = async (write: (stamp: string, performedOn: string) => Promise<string>): Promise<string | null> => {
    setError(null)
    try {
      if (!ready) return null
      const rows = await db.workoutSessions.toArray()
      const date = (row: typeof rows[number]) => typeof row.data.startedAt === 'string' ? row.data.startedAt : typeof row.data.performedOn === 'string' ? row.data.performedOn : ''
      const open = rows.filter(row => row.deletedAt == null && row.data.status === 'DRAFT').sort((a, b) =>
        date(b).localeCompare(date(a)) || b.id.localeCompare(a.id))[0]
      if (open) {
        const routine = typeof open.data.routineId === 'string' ? await db.routines.get(open.data.routineId) : undefined
        const name = typeof routine?.data.name === 'string' ? routine.data.name : 'Session'
        const answer = await new Promise<string | null>(resolve => setPending({ id: open.id, name, finish: resolve }))
        setPending(null)
        if (answer !== 'start') return answer
      }
      const stamp = now()
      return await write(stamp, start.startDay(stamp, -new Date(stamp).getTimezoneOffset()))
    }
    catch (cause) { setError(cause instanceof Error ? cause.message : 'Could not start session'); return null }
  }
  return {
    error, ready, mirrors,
    openSession: pending,
    resumeOpen: () => pending?.finish(pending.id),
    startAnyway: () => pending?.finish('start'),
    cancelOpen: () => pending?.finish(null),
    startBlank: (placeId: string | null = null) => attempt((stamp, day) =>
      start.startBlank(placeId, stamp, day)),
    startFrom: (routineId: string, placeId?: string | null) => {
      if (!ready) return Promise.resolve(null)
      return attempt((stamp, day) => start.startFrom(routineId, placeId, stamp, day, mirrors!))
    },
  }
}
