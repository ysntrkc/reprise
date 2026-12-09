import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import { uuidv7 } from '../../lib/uuidv7'
import type { MeasurementFieldKey } from './fields'
import {
  parseMeasurement,
  parseMeasurementPage,
  parseMeasurementSeries,
  type BodyMeasurement,
  type MeasurementDraft,
  type MeasurementPage,
  type MeasurementSeries,
} from './schema'

export const MEASUREMENT_NEEDS_CONNECTION = 'Measurement changes need a connection'

export type MeasurementListQuery = {
  from: string | null
  to: string | null
  cursor: string | null
  limit: number
}

export function buildMeasurementListPath(query: MeasurementListQuery): string {
  const params = new URLSearchParams()
  if (query.from !== null) params.set('from', query.from)
  if (query.to !== null) params.set('to', query.to)
  if (query.cursor !== null) params.set('cursor', query.cursor)
  params.set('limit', String(query.limit))
  return `/body-measurements?${params.toString()}`
}

export async function listMeasurements(
  api: ApiClient,
  query: MeasurementListQuery,
): Promise<MeasurementPage> {
  return parseMeasurementPage(await api.request<unknown>(buildMeasurementListPath(query)))
}

export async function getMeasurement(api: ApiClient, id: string): Promise<BodyMeasurement> {
  return parseMeasurement(await api.request<unknown>(`/body-measurements/${id}`))
}

export async function getMeasurementOn(
  api: ApiClient,
  measuredOn: string,
): Promise<BodyMeasurement | undefined> {
  const page = await listMeasurements(api, {
    from: measuredOn,
    to: measuredOn,
    cursor: null,
    limit: 1,
  })
  return page.items[0]
}

export async function createMeasurement(
  api: ApiClient,
  draft: MeasurementDraft,
): Promise<BodyMeasurement> {
  requireOnline(MEASUREMENT_NEEDS_CONNECTION)
  return parseMeasurement(
    await api.request<unknown>('/body-measurements', {
      method: 'POST',
      body: JSON.stringify({ id: uuidv7(), ...draft }),
    }),
  )
}

export async function updateMeasurement(
  api: ApiClient,
  id: string,
  version: number,
  draft: MeasurementDraft,
): Promise<BodyMeasurement> {
  requireOnline(MEASUREMENT_NEEDS_CONNECTION)
  return parseMeasurement(
    await api.request<unknown>(`/body-measurements/${id}`, {
      method: 'PUT',
      headers: { 'If-Match': String(version) },
      body: JSON.stringify(draft),
    }),
  )
}

export async function removeMeasurement(
  api: ApiClient,
  id: string,
  version: number,
): Promise<void> {
  requireOnline(MEASUREMENT_NEEDS_CONNECTION)
  await api.request(`/body-measurements/${id}`, {
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  })
}

export async function fetchMeasurementSeries(
  api: ApiClient,
  field: MeasurementFieldKey,
  from: string | null,
  to: string | null,
): Promise<MeasurementSeries> {
  const params = new URLSearchParams({ field })
  if (from !== null) params.set('from', from)
  if (to !== null) params.set('to', to)
  return parseMeasurementSeries(
    await api.request<unknown>(`/body-measurements/series?${params.toString()}`),
  )
}
