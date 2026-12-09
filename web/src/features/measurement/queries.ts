import {
  useInfiniteQuery,
  useQuery,
  type InfiniteData,
  type UseInfiniteQueryResult,
  type UseQueryResult,
} from '@tanstack/react-query'
import { api } from '../../api/instance'
import {
  fetchMeasurementSeries,
  listMeasurements,
} from './api'
import type { MeasurementFieldKey } from './fields'
import type { MeasurementPage, MeasurementSeries } from './schema'

export const MEASUREMENTS_KEY = 'measurements'

export const measurementKeys = {
  all: [MEASUREMENTS_KEY] as const,
  list: (limit: number) => [MEASUREMENTS_KEY, 'list', limit] as const,
  item: (id: string) => [MEASUREMENTS_KEY, 'item', id] as const,
  series: (field: MeasurementFieldKey, from: string | null, to: string | null) =>
    [MEASUREMENTS_KEY, 'series', field, from, to] as const,
}

/**
 * Every page the user has asked for, newest first, following the server's own cursor. One query
 * holds all loaded pages, so invalidating `measurementKeys.all` after a write refetches them
 * together rather than leaving an older page stale beside a fresh first one.
 */
export function useMeasurementList(
  limit: number,
): UseInfiniteQueryResult<InfiniteData<MeasurementPage, string | null>, Error> {
  return useInfiniteQuery({
    queryKey: measurementKeys.list(limit),
    initialPageParam: null as string | null,
    queryFn: ({ pageParam }) =>
      listMeasurements(api, { from: null, to: null, cursor: pageParam, limit }),
    getNextPageParam: (last) => (last.hasMore ? last.nextCursor : undefined),
  })
}

export function useMeasurementSeries(
  field: MeasurementFieldKey,
  from: string | null = null,
  to: string | null = null,
): UseQueryResult<MeasurementSeries, Error> {
  return useQuery({
    queryKey: measurementKeys.series(field, from, to),
    queryFn: () => fetchMeasurementSeries(api, field, from, to),
  })
}
