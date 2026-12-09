import { useLiveQuery } from 'dexie-react-hooks'
import { db, SESSION_KEY } from '../../../db/schema'

/**
 * Distinguishes "the IndexedDB read has not resolved yet" from "it resolved to nobody signed in".
 *
 * Both would otherwise be `undefined`: `db.session.get` resolves to `undefined` when there is no
 * session row, and that is indistinguishable from `useLiveQuery`'s own default value of `undefined`
 * before the first emission. dexie-react-hooks only re-renders when the emitted value differs from
 * what it already holds (`useObservable`'s `current.result !== val` check), so on the "nobody is
 * signed in" path the emission is skipped and the hook would report `loading: true` forever — the
 * exact case a fresh device or a signed-out user hits first. A `unique symbol` default can never
 * collide with a real emission, so the transition out of loading always fires.
 */
const PENDING: unique symbol = Symbol('session-pending')

/**
 * Whether the user is signed in, read from IndexedDB rather than from token validity.
 *
 * An expired access token means the sync loop cannot run. It does not mean the user is logged out,
 * and it must never gate the UI or block a local write — that is the whole of spec §3.1.
 */
export function useSession(): { user: Record<string, unknown> | null; loading: boolean } {
  const record = useLiveQuery(async () => (await db.session.get(SESSION_KEY)) ?? null, [], PENDING)
  if (record === PENDING) return { user: null, loading: true }
  return { user: record?.user ?? null, loading: false }
}
