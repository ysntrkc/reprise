import { describe, expect, it } from 'vitest'
import { parseProgression, parseRecords, StatsSchemaError } from './schema'

const EXERCISE = '018f2c00-0000-7000-8000-000000000001'
const SESSION_1 = '018f3000-0000-7000-8000-000000000001'
const SESSION_2 = '018f3000-0000-7000-8000-000000000002'

const progression = (overrides: Record<string, unknown> = {}) => ({
  exerciseId: EXERCISE,
  exerciseName: 'Bench Press',
  metric: 'EST_ONE_REP_MAX',
  unit: 'kg',
  points: [
    { date: '2026-07-18', value: 90, sessionId: SESSION_1 },
    { date: '2026-08-09', value: 102.5, sessionId: SESSION_2, changePercent: 13.89 },
  ],
  trend: { direction: 'UP', totalChange: 12.5, totalChangePercent: 13.89 },
  ...overrides,
})

const record = (overrides: Record<string, unknown> = {}) => ({
  exerciseId: EXERCISE,
  exerciseName: 'Bench Press',
  recordType: 'EST_1RM',
  value: 102.5,
  unit: 'kg',
  achievedOn: '2026-08-09',
  sessionId: SESSION_2,
  producingSet: { reps: 3, weightKg: 95, perSide: false },
  ...overrides,
})

describe('parseProgression', () => {
  it('should_parseDistance_when_theServerReturnsItsSeries', () => {
    // Given/When
    const parsed = parseProgression(progression({ metric: 'DISTANCE', unit: 'km' }))

    // Then
    expect(parsed.metric).toBe('DISTANCE')
  })

  it('should_normaliseAbsentOptionalFieldsToNull_when_theServerOmitsThem', () => {
    // given / when
    const parsed = parseProgression(progression())

    // then: the first point carries no changePercent on the wire; here it is an explicit null
    expect(parsed.points[0]).toEqual({ date: '2026-07-18', value: 90, sessionId: SESSION_1, changePercent: null })
    expect(parsed.points[1]?.changePercent).toBe(13.89)
    expect(parsed.trend).toEqual({ direction: 'UP', totalChange: 12.5, totalChangePercent: 13.89 })
  })

  it('should_treatNullAndAbsentAlike_when_readingOptionalFields', () => {
    // given / when
    const withNull = parseProgression(progression({ trend: null, points: null }))
    const absent = parseProgression({ exerciseId: EXERCISE, exerciseName: 'Bench Press', metric: 'DURATION', unit: 's' })

    // then
    expect(withNull.trend).toBeNull()
    expect(withNull.points).toEqual([])
    expect(absent.trend).toBeNull()
    expect(absent.points).toEqual([])
  })

  it('should_reject_when_aFieldTheScreenNeedsIsMissingOrUnknown', () => {
    // given / when / then
    expect(() => parseProgression(progression({ exerciseName: undefined }))).toThrow(StatsSchemaError)
    expect(() => parseProgression(progression({ metric: 'MAX_REPS' }))).toThrow(StatsSchemaError)
    expect(() =>
      parseProgression(progression({ trend: { direction: 'SIDEWAYS', totalChange: 0 } })),
    ).toThrow(StatsSchemaError)
    expect(() =>
      parseProgression(progression({ points: [{ date: '2026-02-30', value: 1, sessionId: SESSION_1 }] })),
    ).toThrow(StatsSchemaError)
  })
})

describe('parseRecords', () => {
  it('should_parseMaxDistance_when_theServerReturnsItsRecord', () => {
    // Given/When
    const parsed = parseRecords({ items: [record({ recordType: 'MAX_DISTANCE', unit: 'km', value: 10,
      producingSet: { distanceKm: 10 } })] })

    // Then
    expect(parsed[0]?.recordType).toBe('MAX_DISTANCE')
    expect(parsed[0]?.producingSet?.distanceKm).toBe(10)
  })

  it('should_readEveryRecord_when_theBodyIsWellFormed', () => {
    // given / when
    const parsed = parseRecords({ items: [record(), record({ recordType: 'MAX_VOLUME', value: 960, producingSet: null })] })

    // then
    expect(parsed).toHaveLength(2)
    expect(parsed[0]?.producingSet).toEqual({ reps: 3, weightKg: 95, perSide: false, durationSeconds: null, distanceKm: null })
    expect(parsed[1]?.producingSet).toBeNull()
  })

  it('should_defaultMissingPieces_when_theServerOmitsThem', () => {
    // given / when
    const parsed = parseRecords({ items: [record({ producingSet: { reps: 8 } }), record({ producingSet: undefined })] })

    // then: an absent perSide is false, an absent producingSet is null
    expect(parsed[0]?.producingSet).toEqual({ reps: 8, weightKg: null, perSide: false, durationSeconds: null, distanceKm: null })
    expect(parsed[1]?.producingSet).toBeNull()
    expect(parseRecords({})).toEqual([])
  })

  it('should_rejectTheWholeResponse_when_anyRecordIsUnreadable', () => {
    // given / when / then: a partially drawn board is worse than an honest error
    expect(() => parseRecords({ items: [record(), record({ recordType: 'TOP_SET_WEIGHT' })] })).toThrow(
      StatsSchemaError,
    )
  })
})
