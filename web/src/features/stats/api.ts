import type { ApiClient } from '../../api/client'
import { parseProgression, parseRecords, type MetricType, type PersonalRecord, type Progression } from './schema'

export type ProgressionQuery = {
  readonly exerciseId: string
  readonly metric: MetricType
  readonly from: string | null
  readonly to: string | null
}

/**
 * The `ApiClient` is a parameter, as in `features/exercise/writes.ts`, so tests drive a real client
 * against MSW. Bounds are omitted rather than sent empty: a repeated parameter is a 400
 * (`QueryParameterValidation.requireKnown`), and a blank one is read as absent
 * (`ProgressionCriteria.from`) — so an empty `from=` would silently mean something else.
 */
export async function fetchProgression(api: ApiClient, query: ProgressionQuery): Promise<Progression> {
  const params = new URLSearchParams({ exerciseId: query.exerciseId, metric: query.metric })
  if (query.from !== null) params.set('from', query.from)
  if (query.to !== null) params.set('to', query.to)
  return parseProgression(await api.request<unknown>(`/analytics/progression?${params.toString()}`))
}

/** `null` asks for every exercise the caller has history for — the records board (spec S2). */
export async function fetchRecords(api: ApiClient, exerciseId: string | null): Promise<PersonalRecord[]> {
  const path =
    exerciseId === null
      ? '/analytics/personal-records'
      : `/analytics/personal-records?${new URLSearchParams({ exerciseId }).toString()}`
  return parseRecords(await api.request<unknown>(path))
}
