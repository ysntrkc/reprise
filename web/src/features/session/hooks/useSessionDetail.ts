import { useLiveQuery } from 'dexie-react-hooks'
import { db, type MirroredRow, type RepriseDb } from '../../../db/schema'

export async function sessionDetail(database: RepriseDb, id: string): Promise<MirroredRow | null> {
  return (await database.workoutSessions.get(id)) ?? null
}

/**
 * `undefined` and `null` mean different things, and the caller must keep them apart: `undefined`
 * is `useLiveQuery`'s own signal that the read has not resolved yet; `null` is this hook's signal
 * that the read settled and the session is not mirrored on this device. `useLiveQuery` re-runs on
 * every local write, so a set logged through `writes.ts` is on screen without anything
 * invalidating a cache.
 *
 * `id === undefined` — no id to look up yet, e.g. before a route param resolves — also answers
 * `undefined`: nothing was searched, so there is nothing to report as missing, and the caller
 * should keep showing its loading state rather than flash a "not found" it would have to
 * withdraw the moment an id arrives.
 */
export function useSessionDetail(id: string | undefined): MirroredRow | null | undefined {
  return useLiveQuery(
    () => (id === undefined ? Promise.resolve(undefined) : sessionDetail(db, id)),
    [id],
  )
}
