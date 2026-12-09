import { useLiveQuery } from 'dexie-react-hooks'
import { db } from '../../db/schema'
import { parseRack } from '../equipment/model'
import type { Place } from './types'

/**
 * Active places, alphabetical, by default — matching `useRoutines`' established shape
 * (`features/routine/hooks/useRoutines.ts`) once `includeArchived` is true: archived rows are
 * included but sorted last, then by name, rather than interleaved.
 *
 * This hook used to take no parameter, on the stated grounds that Task 12 (archiving is the
 * removal affordance) was the only caller in sight and it saw no archived row. Task 12 is the
 * "future screen" that earlier comment named: the Places settings page lists archived places
 * behind a collapsed toggle and can un-archive them, and the three place pickers built on this
 * hook must resolve the *name* of an archived place a session or routine already references even
 * while offering only active ones as choices (RULING 3 of the Task 12 brief) — both need every row,
 * not just the active ones.
 *
 * `archived !== true` rather than `=== false`, for the reason `useRoutines` documents
 * (`features/routine/hooks/useRoutines.ts:13-15`): a row written by this client before the field
 * existed has no key at all, and that row is active.
 *
 * `row.deletedAt` is checked too, defensively rather than because it is ever non-null today: all
 * six sites that write a `MirroredRow` set it to a literal `null` — `db/sync.ts:79` (the pull
 * path's `toRow`), `routine/writes.ts:75`, `session/writes.ts:34`, `sync/resolve.ts:81` and
 * `:168`, and this feature's own `writes.ts:46`. `resolve.ts` is worth naming rather than
 * summarising: it is where a place conflict is settled, so a reader working on conflicts must not
 * conclude from a short list that it leaves this table alone. The check guards against a future
 * server-driven tombstone the mirror does not yet produce, not against a case that can occur now.
 *
 * The `Place` is built here, not cast from `data`. What `data` holds depends on where the row came
 * from: `toRow` stores the whole pulled payload, so a *pulled* place's `data` does carry `id` and
 * `version`, while a locally written row's holds only the two fields `PlaceDraft` carries. So
 * `row.data as Place` is right for one origin and yields `undefined` for both fields on the other
 * — the asymmetry is what made it hard to see, because the three seeded defaults looked correct in
 * the same list where every place the user made was missing its id. The row's own columns are the
 * only ones present for every row regardless of origin, which is why they are read from there.
 *
 * `name` is coerced with `String(...)` where `archived` is normalised with `=== true`, and the two
 * are not the same case. A row with no `archived` key is a real historical shape — `useRoutines`
 * documents it, and a row written before the field existed is active. `name` has never been
 * optional in any version of this writer or of `PlaceResponse`, and is `@NotBlank` on both request
 * DTOs, so the coercion narrows a type rather than defending against a shape that occurs.
 */
export function usePlaces(includeArchived = false): Place[] | undefined {
  return useLiveQuery(async () => {
    const rows = await db.places.toArray()
    return rows
      .filter((row) => row.deletedAt == null && (includeArchived || row.data.archived !== true))
      .map((row) => ({
        id: row.id,
        version: row.version,
        name: String(row.data.name),
        archived: row.data.archived === true,
        mode: row.data.mode === 'DESCRIBED' ? ('DESCRIBED' as const) : ('INFERRED' as const),
        equipment: parseRack(row.data.equipment),
      }))
      .sort(
        (a, b) =>
          Number(a.archived) - Number(b.archived) || a.name.localeCompare(b.name),
      )
  }, [includeArchived])
}
