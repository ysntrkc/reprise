import { useLiveQuery } from 'dexie-react-hooks'
import { db, type RepriseDb } from '../../../db/schema'
import { parseExercises, type CatalogueExercise } from '../catalogue'
import { EMPTY_CRITERIA, filterExercises } from '../filter'

/** Omitted equipment keeps the routine picker's blank search empty; explicit null browses All. */
export async function searchExercises(database: RepriseDb, query: string, equipment?: string | null): Promise<CatalogueExercise[]> {
  if (query.trim().length === 0 && equipment === undefined) return []
  return filterExercises(parseExercises(await database.exercises.toArray()), {
    ...EMPTY_CRITERIA, q: query, equipment: equipment ?? null,
  })
}

export function useExerciseSearch(query: string, equipment?: string | null): CatalogueExercise[] | undefined {
  return useLiveQuery(() => searchExercises(db, query, equipment), [query, equipment])
}
