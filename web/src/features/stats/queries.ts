import { skipToken, useQuery, type UseQueryResult } from '@tanstack/react-query'
import { api } from '../../api/instance'
import { fetchProgression, fetchRecords, type ProgressionQuery } from './api'
import type { PersonalRecord, Progression } from './schema'

/** Everything this feature caches hangs off this one root, so one invalidation reaches all of it. */
export const STATS_KEY = 'stats'

/** The key of a query that must never resolve to anyone's data. */
const NOTHING = 'none'

export function recordsKey(exerciseId: string | null): readonly unknown[] {
  return [STATS_KEY, 'records', exerciseId ?? 'all']
}

export function progressionKey(query: ProgressionQuery): readonly unknown[] {
  return [STATS_KEY, 'progression', query.exerciseId, query.metric, query.from, query.to]
}

/** The records board: every exercise the caller has history for (spec S2). */
export function useAllRecords(): UseQueryResult<PersonalRecord[], Error> {
  return useQuery({ queryKey: recordsKey(null), queryFn: () => fetchRecords(api, null) })
}

/**
 * One exercise's records, and what decides which metrics are offered.
 *
 * The disabled key is deliberately NOT `recordsKey(null)`: that is the board's own key, and a
 * disabled query sitting on it would render the whole board's records as this exercise's.
 */
export function useExerciseRecords(exerciseId: string | null): UseQueryResult<PersonalRecord[], Error> {
  return useQuery({
    queryKey: exerciseId === null ? [STATS_KEY, 'records', NOTHING] : recordsKey(exerciseId),
    queryFn: exerciseId === null ? skipToken : () => fetchRecords(api, exerciseId),
  })
}

/**
 * One progression series. `null` while there is nothing to ask for — before the records answer,
 * there is no metric to ask under.
 *
 * `placeholderData` keeps the previous chart on screen across a metric or range change so the
 * layout does not jump, but only for the same exercise: `/stats/:a` → `/stats/:b` keeps one
 * component instance, so an unconditional `keepPreviousData` would draw A's line under B's name.
 */
export function useProgression(query: ProgressionQuery | null): UseQueryResult<Progression, Error> {
  return useQuery({
    queryKey: query === null ? [STATS_KEY, 'progression', NOTHING] : progressionKey(query),
    queryFn: query === null ? skipToken : () => fetchProgression(api, query),
    placeholderData: (previous) =>
      previous !== undefined && previous.exerciseId === query?.exerciseId ? previous : undefined,
  })
}
