import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { boardRows, HEADLINE_COUNT, inRecordOrder, METRIC_LABELS, RECORD_LABELS, offeredMetrics, resolveMetric, writeMetric } from './metrics'
import type { MetricType, PersonalRecord, RecordType } from './schema'

const BENCH = '018f2c00-0000-7000-8000-0000000000b1'
const PLANK = '018f2c00-0000-7000-8000-0000000000c1'
const ROW = '018f2c00-0000-7000-8000-0000000000d1'

const record = (
  exerciseId: string,
  exerciseName: string,
  recordType: RecordType,
  achievedOn: string,
): PersonalRecord => ({
  exerciseId,
  exerciseName,
  recordType,
  value: 1,
  unit: 'kg',
  achievedOn,
  sessionId: `${exerciseId}-${recordType}`,
  producingSet: null,
})

describe('offeredMetrics', () => {
  it('should_offerDistance_when_aMaxDistanceRecordExists', () => {
    // Given
    const records = [record(ROW, 'Run', 'MAX_DISTANCE', '2026-08-01')]

    // When/Then
    expect(offeredMetrics(records)).toEqual(['DISTANCE'])
  })

  it('should_offerOnlyMetricsWithARecord_when_givenAnExercisesRecords', () => {
    // given: a weighted lift with every weight-based record but no duration
    const records = [
      record(BENCH, 'Bench Press', 'MAX_REPS', '2026-08-01'),
      record(BENCH, 'Bench Press', 'MAX_VOLUME', '2026-08-01'),
      record(BENCH, 'Bench Press', 'MAX_WEIGHT', '2026-08-01'),
      record(BENCH, 'Bench Press', 'EST_1RM', '2026-08-01'),
    ]

    // when / then: in the fixed order, and MAX_REPS offers no metric at all
    expect(offeredMetrics(records)).toEqual(['EST_ONE_REP_MAX', 'TOP_SET_WEIGHT', 'TOTAL_VOLUME'])
  })

  it('should_offerOnlyTime_when_theExerciseIsAHold', () => {
    // given / when / then
    expect(offeredMetrics([record(PLANK, 'Plank', 'MAX_DURATION', '2026-08-01')])).toEqual(['DURATION'])
  })

  it('should_offerNothing_when_thereAreNoRecords', () => {
    // given / when / then
    expect(offeredMetrics([])).toEqual([])
  })
})

describe('resolveMetric', () => {
  it('should_honourTheUrl_when_theMetricIsOffered', () => {
    // given / when / then
    expect(resolveMetric('TOTAL_VOLUME', ['EST_ONE_REP_MAX', 'TOTAL_VOLUME'])).toBe('TOTAL_VOLUME')
  })

  it('should_fallBackToTheFirstOffered_when_theUrlNamesSomethingElse', () => {
    // given / when / then
    expect(resolveMetric('DURATION', ['EST_ONE_REP_MAX', 'TOTAL_VOLUME'])).toBe('EST_ONE_REP_MAX')
    expect(resolveMetric(null, ['TOP_SET_WEIGHT'])).toBe('TOP_SET_WEIGHT')
    expect(resolveMetric('garbage', [])).toBeNull()
  })
})

describe('writeMetric', () => {
  it('should_omitTheParam_when_theMetricIsTheDefault', () => {
    // given / when / then
    expect(writeMetric(new URLSearchParams('metric=TOTAL_VOLUME&range=3m'), 'EST_ONE_REP_MAX', ['EST_ONE_REP_MAX', 'TOTAL_VOLUME']).toString()).toBe(
      'range=3m',
    )
  })

  it('should_writeTheParam_when_theMetricIsNotTheDefault', () => {
    // given
    const before = new URLSearchParams('range=3m')

    // when
    const after = writeMetric(before, 'TOTAL_VOLUME', ['EST_ONE_REP_MAX', 'TOTAL_VOLUME'])

    // then: a new object; the one passed in is untouched
    expect(after.toString()).toBe('range=3m&metric=TOTAL_VOLUME')
    expect(before.toString()).toBe('range=3m')
  })
})

describe('boardRows', () => {
  it('should_putTheNewestRecordFirst_when_groupingByExercise', () => {
    // given
    const records = [
      record(ROW, 'Seated Cable Row', 'EST_1RM', '2026-07-01'),
      record(BENCH, 'Bench Press', 'MAX_WEIGHT', '2026-06-01'),
      record(BENCH, 'Bench Press', 'EST_1RM', '2026-08-09'),
      record(PLANK, 'Plank', 'MAX_DURATION', '2026-07-01'),
    ]

    // when
    const rows = boardRows(records)

    // then: Bench's newest record wins; a tie on date falls back to the name
    expect(rows.map((row) => row.exerciseName)).toEqual(['Bench Press', 'Plank', 'Seated Cable Row'])
    expect(rows[0]?.latestAchievedOn).toBe('2026-08-09')
  })

  it('should_headlineTheFirstTwoInPriority_when_anExerciseHasMore', () => {
    // given
    const records = [
      record(BENCH, 'Bench Press', 'MAX_REPS', '2026-08-01'),
      record(BENCH, 'Bench Press', 'MAX_VOLUME', '2026-08-01'),
      record(BENCH, 'Bench Press', 'MAX_WEIGHT', '2026-08-01'),
    ]

    // when
    const [row] = boardRows(records)

    // then: MAX_WEIGHT before MAX_VOLUME before MAX_REPS
    expect(row?.headline.map((r) => r.recordType)).toEqual(['MAX_WEIGHT', 'MAX_VOLUME'])
    expect(row?.headline).toHaveLength(HEADLINE_COUNT)
  })
})

describe('inRecordOrder', () => {
  it('should_sortByTheFixedPriority_when_listingOneExercisesRecords', () => {
    // given
    const records = [
      record(BENCH, 'Bench Press', 'MAX_REPS', '2026-08-01'),
      record(BENCH, 'Bench Press', 'EST_1RM', '2026-08-01'),
      record(BENCH, 'Bench Press', 'MAX_DURATION', '2026-08-01'),
    ]

    // when / then
    expect(inRecordOrder(records).map((r) => r.recordType)).toEqual(['EST_1RM', 'MAX_DURATION', 'MAX_REPS'])
    expect(records[0]?.recordType).toBe('MAX_REPS')
  })
})

type BoardCase = {
  name: string
  expected: unknown
  records: PersonalRecord[]
  requested: string | null
  offered: MetricType[]
}

describe('contract/stats-board.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-board.json'), 'utf8')) as Record<string, BoardCase[]>
  const types = (records: PersonalRecord[]) => records.map((record) => record.recordType)
  const run: Record<string, (c: BoardCase) => unknown> = {
    boardRows: (c) => boardRows(c.records).map((row) => ({ ...row, headline: types(row.headline) })),
    offeredMetrics: (c) => offeredMetrics(c.records),
    resolveMetric: (c) => resolveMetric(c.requested, c.offered),
    inRecordOrder: (c) => types(inRecordOrder(c.records)),
    RECORD_LABELS: () => RECORD_LABELS,
    METRIC_LABELS: () => METRIC_LABELS,
  }

  for (const [key, casesForRule] of Object.entries(cases)) {
    it.each(casesForRule)(`${key}: $name`, (c) => {
      const before = c.records?.slice()
      expect(run[key]!(c)).toEqual(c.expected)
      if (before !== undefined) expect(c.records).toEqual(before)
    })
  }
})
