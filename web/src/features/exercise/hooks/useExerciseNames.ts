import { useLiveQuery } from 'dexie-react-hooks'
import { db, type MirroredRow } from '../../../db/schema'
import { parseExercise, type CatalogueExercise } from '../catalogue'

export function useExerciseNames(exerciseIds: string[]) {
  const key = exerciseIds.join(',')
  const found = useLiveQuery(async () => {
    const rows = exerciseIds.length === 0 ? [] : await db.exercises.bulkGet(exerciseIds)
    return { key, rows }
    // `key` is exerciseIds, joined into one stable string so this doesn't re-run on every render
    // over a fresh array with the same contents.
  }, [key])

  const loaded = found !== undefined && found.key === key
  const rows = loaded ? found.rows.filter((row): row is MirroredRow => row !== undefined) : []
  return {
    catalogue: Object.fromEntries(rows.map((row) => [row.id, parseExercise(row)])),
    loaded,
  }
}

export function exerciseHeading(
  entry: { exerciseId?: string | null; customName?: string | null },
  catalogue: Record<string, CatalogueExercise | null | undefined>,
  loaded: boolean,
): string {
  if (entry.exerciseId == null) {
    return entry.customName ?? 'Exercise'
  }
  if (!loaded) {
    return 'Resolving exercise name…'
  }
  return catalogue[entry.exerciseId]?.name ?? entry.customName ?? 'Exercise'
}
