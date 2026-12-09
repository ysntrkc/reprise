import { describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import {
  buildMeasurementListPath,
  createMeasurement,
  fetchMeasurementSeries,
  getMeasurementOn,
  removeMeasurement,
  updateMeasurement,
} from './api'
import { MEASUREMENT_FIELDS } from './fields'
import {
  measurementDraftSchema,
  parseMeasurement,
  type BodyMeasurement,
  type MeasurementPage,
  type MeasurementPoint,
  type MeasurementSeries,
} from './schema'
import type { components } from '../../api/types'

const VALID = {
  measuredOn: '2026-09-22',
  weightKg: 80,
  bodyFatPercent: 20,
  waistCm: 90,
  chestCm: 100,
  hipCm: 95,
  armCm: 35,
  thighCm: 58,
  neckCm: 39,
  note: 'Morning',
}

const RESPONSE = {
  id: '0199a1b2-c3d4-7000-8000-000000000001',
  ...VALID,
  version: 1,
  updatedAt: '2026-09-22T08:00:00Z',
}

// The mock is returned beside the client rather than read back off it: `ApiClient.request` is a
// method, so asserting on `api.request` passes it unbound.
function client(body: unknown = RESPONSE) {
  const request = vi.fn().mockResolvedValue(body)
  const api: ApiClient = { request, download: vi.fn() } as never
  return { api, request }
}

type Schemas = components['schemas']
type SameKeys<A, B> = [Exclude<keyof A, keyof B>, Exclude<keyof B, keyof A>] extends [never, never]
  ? true
  : false

describe('measurement contract', () => {
  it('should_nameExactlyTheServersFields_when_theClientParsesAResponse', () => {
    // Given: types.ts is generated from docs/openapi.json, which OpenApiSnapshotIT holds to the
    // server's own document, so these bind each parsed shape to what the server actually sends. A
    // field the server never emits would make every parse throw — a failure no fixture written by
    // hand can reveal, because the fixture invents the field too.
    const response: SameKeys<BodyMeasurement, Schemas['BodyMeasurementResponse']> = true
    const page: SameKeys<MeasurementPage, Schemas['CursorPageBodyMeasurementResponse']> = true
    const series: SameKeys<MeasurementSeries, Schemas['MeasurementSeriesResponse']> = true
    const point: SameKeys<MeasurementPoint, Schemas['Point']> = true

    // When/Then: the proof is `npm run typecheck`; this only keeps the bindings referenced
    expect([response, page, series, point]).toEqual([true, true, true, true])
  })

  it('should_parseTheServersOwnShape_when_unsetFieldsArriveAsNull', () => {
    // Given: exactly the fields BodyMeasurementResponse serialises, unset ones as JSON null
    const body = {
      id: '0199a1b2-c3d4-7000-8000-000000000001',
      measuredOn: '2026-08-22',
      weightKg: 80.25,
      bodyFatPercent: null,
      waistCm: null,
      chestCm: null,
      hipCm: null,
      armCm: null,
      thighCm: null,
      neckCm: null,
      note: null,
      version: 0,
      updatedAt: '2026-08-22T08:00:00Z',
    }

    // When
    const parsed = parseMeasurement(body)

    // Then
    expect(parsed.weightKg).toBe(80.25)
    expect(parsed.waistCm).toBeUndefined()
    expect(parsed.note).toBeUndefined()
  })
})

describe('measurement fields', () => {
  it('should_defineEveryMeasuredFieldOnce_when_theFeatureIsBuilt', () => {
    // Given/When/Then
    expect(MEASUREMENT_FIELDS).toEqual([
      { key: 'weightKg', label: 'Weight', unit: 'kg', step: 0.01, min: 20, max: 500 },
      {
        key: 'bodyFatPercent',
        label: 'Body fat',
        unit: '%',
        step: 0.1,
        min: 1,
        max: 75,
      },
      { key: 'waistCm', label: 'Waist', unit: 'cm', step: 0.1, min: 10, max: 300 },
      { key: 'chestCm', label: 'Chest', unit: 'cm', step: 0.1, min: 10, max: 300 },
      { key: 'hipCm', label: 'Hip', unit: 'cm', step: 0.1, min: 10, max: 300 },
      { key: 'armCm', label: 'Arm', unit: 'cm', step: 0.1, min: 10, max: 300 },
      { key: 'thighCm', label: 'Thigh', unit: 'cm', step: 0.1, min: 10, max: 300 },
      { key: 'neckCm', label: 'Neck', unit: 'cm', step: 0.1, min: 10, max: 300 },
    ])
  })
})

describe('measurementDraftSchema', () => {
  it.each([
    ['weightKg', 19.99, 500.01],
    ['bodyFatPercent', 0.9, 75.1],
    ['waistCm', 9.9, 300.1],
    ['chestCm', 9.9, 300.1],
    ['hipCm', 9.9, 300.1],
    ['armCm', 9.9, 300.1],
    ['thighCm', 9.9, 300.1],
    ['neckCm', 9.9, 300.1],
  ] as const)(
    'should_rejectBothRangeBoundaries_when_%sIsOutsideItsServerRange',
    (key, below, above) => {
      // Given
      const schema = measurementDraftSchema('2026-09-22')

      // When/Then
      expect(schema.safeParse({ measuredOn: '2026-09-22', [key]: below }).success).toBe(false)
      expect(schema.safeParse({ measuredOn: '2026-09-22', [key]: above }).success).toBe(false)
    },
  )

  it('should_rejectFutureDatesLongNotesAndEmptyMeasurements_when_submitted', () => {
    // Given
    const schema = measurementDraftSchema('2026-09-22')

    // When/Then
    expect(schema.safeParse({ measuredOn: '2026-09-23', weightKg: 80 }).success).toBe(false)
    expect(
      schema.safeParse({ measuredOn: '2026-09-22', weightKg: 80, note: 'x'.repeat(1001) }).success,
    ).toBe(false)
    expect(schema.safeParse({ measuredOn: '2026-09-22', note: 'Only a note' }).success).toBe(false)
  })

  it('should_turnServerNullsIntoUndefined_when_aMeasurementIsParsed', () => {
    // Given/When
    const parsed = parseMeasurement({
      ...RESPONSE,
      bodyFatPercent: null,
      waistCm: null,
      note: null,
    })

    // Then
    expect(parsed.bodyFatPercent).toBeUndefined()
    expect(parsed.waistCm).toBeUndefined()
    expect(parsed.note).toBeUndefined()
  })

  it('should_acceptVersionZero_when_aFreshMeasurementIsParsed', () => {
    // Given/When
    const parsed = parseMeasurement({ ...RESPONSE, version: 0 })

    // Then
    expect(parsed.version).toBe(0)
  })
})

describe('measurement API', () => {
  it('should_omitAbsentListBounds_when_buildingTheRequest', () => {
    // Given/When/Then
    expect(
      buildMeasurementListPath({ from: null, to: null, cursor: null, limit: 50 }),
    ).toBe('/body-measurements?limit=50')
  })

  it('should_fetchOneDateThroughTheListEndpoint_when_resolvingADuplicate', async () => {
    // Given
    const { api, request } = client({ items: [RESPONSE], nextCursor: null, hasMore: false })

    // When
    await getMeasurementOn(api, '2026-09-22')

    // Then
    expect(request).toHaveBeenCalledWith(
      '/body-measurements?from=2026-09-22&to=2026-09-22&limit=1',
    )
  })

  it('should_sendPostAndPutDirectlyThroughApiClient_when_saving', async () => {
    // Given
    const { api, request } = client()

    // When
    await createMeasurement(api, VALID)
    await updateMeasurement(api, RESPONSE.id, 3, VALID)

    // Then
    expect(request).toHaveBeenNthCalledWith(
      1,
      '/body-measurements',
      expect.objectContaining({ method: 'POST' }),
    )
    expect(request).toHaveBeenNthCalledWith(
      2,
      `/body-measurements/${RESPONSE.id}`,
      expect.objectContaining({ method: 'PUT', headers: { 'If-Match': '3' } }),
    )
  })

  it('should_buildTheWhitelistedSeriesRequest_when_aFieldIsSelected', async () => {
    // Given
    const { api, request } = client({ field: 'weightKg', unit: 'kg', points: [] })

    // When
    await fetchMeasurementSeries(api, 'weightKg', '2026-01-01', null)

    // Then
    expect(request).toHaveBeenCalledWith(
      '/body-measurements/series?field=weightKg&from=2026-01-01',
    )
  })

  it('should_refuseAWriteBeforeFetch_when_theDeviceIsOffline', async () => {
    // Given
    vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(false)
    const { api, request } = client()

    // When/Then
    await expect(createMeasurement(api, VALID)).rejects.toBeInstanceOf(OfflineError)
    expect(request).not.toHaveBeenCalled()
  })

  it('should_sendTheRowVersion_when_deletingAMeasurement', async () => {
    // Given
    vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(true)
    const { api, request } = client()

    // When
    await removeMeasurement(api, RESPONSE.id, 7)

    // Then
    expect(request).toHaveBeenCalledWith(`/body-measurements/${RESPONSE.id}`, {
      method: 'DELETE',
      headers: { 'If-Match': '7' },
    })
  })
})
