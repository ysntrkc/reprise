import { useQueryClient } from '@tanstack/react-query'
import { useLiveQuery } from 'dexie-react-hooks'
import { useEffect, useRef } from 'react'
import { db } from '../../db/schema'
import { STATS_KEY } from './queries'

/**
 * How many logged sessions the server has not seen yet.
 *
 * The one thing this feature reads from IndexedDB, and it writes nothing. `filter` rather than
 * `where('entityType')`: the outbox's only indexes are the compound primary key
 * `[entityType+entityId]` and `queuedAt`, so a single-field `where` would throw. The queue holds a
 * handful of rows at most.
 *
 * When it drains to zero the stats cache is invalidated, so the numbers catch up on their own —
 * the accepted consequence of S1 is that the server lags the device, and this is what closes it.
 */
export function useUnsyncedSessions(): number {
  const count = useLiveQuery(
    () => db.outbox.filter((mutation) => mutation.entityType === 'WORKOUT_SESSION').count(),
    [],
  )
  const client = useQueryClient()
  // `null` until the first read resolves: an unresolved read is not "zero", and treating it as one
  // would fire an invalidation on every mount.
  const previous = useRef<number | null>(null)

  useEffect(() => {
    if (count === undefined) return
    const before = previous.current
    previous.current = count
    if (before !== null && before > 0 && count === 0) {
      void client.invalidateQueries({ queryKey: [STATS_KEY] })
    }
  }, [count, client])

  return count ?? 0
}
