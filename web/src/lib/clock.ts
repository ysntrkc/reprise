import { useLiveQuery } from 'dexie-react-hooks'
import { db, SYNC_META_KEY } from '../db/schema'

/**
 * The instant to stamp a mutation with, corrected by the offset `pull` measured against the
 * server's own clock.
 *
 * As in 5a, the offset is used to stamp and to display — never to rewrite a stamp already sent.
 */
export function correctedNowIso(offsetMs: number, nowMs: number): string {
  return new Date(nowMs + offsetMs).toISOString()
}

/**
 * Returns a function rather than a value: a component that read an instant at render time would
 * stamp the moment it painted, not the moment the user pressed the button.
 */
export function useCorrectedClock(): () => string {
  const meta = useLiveQuery(() => db.meta.get(SYNC_META_KEY), [])
  const offsetMs = meta?.serverTimeOffsetMs ?? 0
  return () => correctedNowIso(offsetMs, Date.now())
}
