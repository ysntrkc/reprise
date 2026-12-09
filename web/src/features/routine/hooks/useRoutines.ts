import { useLiveQuery } from 'dexie-react-hooks'
import { db, type MirroredRow } from '../../../db/schema'

/**
 * Archived last, then by name.
 *
 * Spec §7 asks for archived routines "rendered muted **and below the active ones**" — the muting
 * says *what* a row is, the ordering says what the list is *for*. Interleaved alphabetically, a
 * disused routine sits between two the user trains today and has to be read and dismissed every
 * time the list is opened; below them, the active set is the top of the screen and the archive is
 * something you scroll to.
 *
 * `archived !== true` rather than `=== false`: `archived` is `boolean` on the response and a
 * primitive, so `default-property-inclusion: non_null` never drops it — but a row written by this
 * client before the field existed has no key at all, and that row is active.
 */
export function useRoutines(includeArchived = false): MirroredRow[] | undefined {
  return useLiveQuery(async () => {
    const rows = await db.routines.toArray()
    const isArchived = (row: MirroredRow): boolean => row.data.archived === true
    return rows
      .filter((row) => includeArchived || !isArchived(row))
      .sort(
        (a, b) =>
          Number(isArchived(a)) - Number(isArchived(b)) ||
          String(a.data.name).localeCompare(String(b.data.name)),
      )
  }, [includeArchived])
}
