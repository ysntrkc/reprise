import { useLiveQuery } from 'dexie-react-hooks'
import { db, type RepriseDb } from '../../../db/schema'
import { parseExercises, type CatalogueExercise } from '../catalogue'
import { filterExercises, type ExerciseCriteria } from '../filter'
import { deriveFacets, type Facets } from '../facets'

/** `all` is every readable mirrored row, unfiltered — for resolving ids (Recently used) to names. */
export type LibraryView = { exercises: CatalogueExercise[]; facets: Facets; all: CatalogueExercise[] }

/** Exported separately from the hook so it is testable without rendering. */
export async function readLibrary(
  database: RepriseDb,
  criteria: ExerciseCriteria,
): Promise<LibraryView> {
  const parsed = parseExercises(await database.exercises.toArray())
  return { exercises: filterExercises(parsed, criteria), facets: deriveFacets(parsed), all: parsed }
}

/**
 * `undefined` while the IndexedDB read has not resolved — a different state from a resolved empty
 * result, and the screen renders each differently.
 *
 * The dependency array holds the criteria's *fields*, not the object: a criteria object is rebuilt
 * on every render of the page that owns it, so passing it whole would re-run the query every
 * render.
 */
export function useExerciseLibrary(criteria: ExerciseCriteria): LibraryView | undefined {
  return useLiveQuery(
    () => readLibrary(db, criteria),
    [criteria.q, criteria.equipment, criteria.muscle, criteria.category, criteria.level, criteria.ownedOnly],
  )
}
