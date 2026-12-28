import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  chartSummary,
  formatDuration,
  formatEstimate,
  formatEstimateRange,
  formatTimerDuration,
  formatPercent,
  formatProducingSet,
  formatRecordValue,
  formatSignedValue,
  formatTrend,
  formatValue,
  unsyncedMessage,
} from './format'
import type { WeightUnit } from '../units/units'
import type { ChartPoint } from './geometry'
import type { PersonalRecord, ProducingSet, Trend } from './schema'

describe('formatEstimate', () => {
  it('should_roundToHalfAKilogram_when_theAccountIsMetric', () => {
    // given / when / then
    expect(formatEstimate(116.67, 'kg')).toBe('116.5 kg')
    expect(formatEstimate(116.8, 'kg')).toBe('117 kg')
    expect(formatEstimate(100, 'kg')).toBe('100 kg')
  })

  it('should_roundToAWholePound_when_theAccountIsImperial', () => {
    // given / when / then
    expect(formatEstimate(116.67, 'lb')).toBe('257 lb')
  })
})

describe('formatValue', () => {
  it('should_formatKilometresWithUpToTwoDecimals_when_unitIsKm', () => {
    // Given/When/Then
    expect(formatValue(5.25, 'km')).toBe('5.25 km')
    expect(formatValue(5, 'km')).toBe('5 km')
  })

  it('should_trimTrailingZerosAndGroupThousands_when_theUnitIsKg', () => {
    // given / when / then
    expect(formatValue(102.5, 'kg')).toBe('102.5 kg')
    expect(formatValue(100, 'kg')).toBe('100 kg')
    expect(formatValue(103.333, 'kg')).toBe('103.33 kg')
    expect(formatValue(12345.5, 'kg')).toBe('12,345.5 kg')
  })

  it('should_showMinutesAndSeconds_when_theUnitIsSeconds', () => {
    // given / when / then
    expect(formatValue(90, 's')).toBe('1:30')
    expect(formatValue(3725, 's')).toBe('1:02:05')
  })

  it('should_countReps_when_theUnitIsReps', () => {
    // given / when / then
    expect(formatValue(1, 'reps')).toBe('1 rep')
    expect(formatValue(12, 'reps')).toBe('12 reps')
  })

  it('should_showTheRawNumberAndUnit_when_theUnitIsUnknown', () => {
    // given / when / then: a unit this bundle predates still renders honestly
    expect(formatValue(7, 'lb')).toBe('7 lb')
  })
})

describe('formatTimerDuration', () => {
  it.each([[0, '0:00'], [300, '5:00'], [2535, '42:15'], [3599, '59:59'], [3600, '1:00:00'], [3725, '1:02:05']])('should_formatTheClockAt%sSeconds', (seconds, expected) => {
    expect(formatTimerDuration(seconds)).toBe(expected)
  })
})

describe('formatDuration', () => {
  it.each([[0, '0:00'], [300, '5:00']])('should_matchRestClockAt%sSeconds', (seconds, expected) => {
    expect(formatDuration(seconds)).toBe(expected)
  })
  it('should_padSeconds_when_underAMinute', () => {
    // given / when / then
    expect(formatDuration(5)).toBe('0:05')
  })
})

describe('formatPercent', () => {
  it('should_signTheChangeWithoutInterpretingIt_when_formatted', () => {
    // given / when / then: a true minus sign, one decimal
    expect(formatPercent(13.89)).toBe('+13.9 %')
    expect(formatPercent(-3.2)).toBe('−3.2 %')
    expect(formatPercent(0)).toBe('0 %')
  })
})

describe('formatSignedValue', () => {
  it('should_signTheUnitValue_when_formatted', () => {
    // given / when / then
    expect(formatSignedValue(12.5, 'kg')).toBe('+12.5 kg')
    expect(formatSignedValue(-5, 'kg')).toBe('−5 kg')
  })
})

describe('formatTrend', () => {
  it('should_describeTheWholeRange_when_aTrendExists', () => {
    // given / when / then
    expect(formatTrend({ direction: 'UP', totalChange: 12.5, totalChangePercent: 13.89 }, 'kg')).toBe(
      '+12.5 kg (+13.9 %) over range',
    )
    expect(formatTrend({ direction: 'DOWN', totalChange: -5, totalChangePercent: -4.76 }, 'kg')).toBe(
      '−5 kg (−4.8 %) over range',
    )
  })

  it('should_omitThePercentage_when_theServerSentNone', () => {
    // given / when / then: a first value of zero yields no percentage, never an infinity
    expect(formatTrend({ direction: 'UP', totalChange: 12.5, totalChangePercent: null }, 'kg')).toBe(
      '+12.5 kg over range',
    )
  })
})

describe('formatProducingSet', () => {
  it('should_showDistanceAndTime_when_theSetLoggedBoth', () => {
    // Given/When/Then
    expect(
      formatProducingSet({ reps: null, weightKg: null, perSide: false, durationSeconds: 3000, distanceKm: 10 }),
    ).toBe('10 km in 50:00')
  })

  it('should_showDistance_when_noOtherMeasureWasLogged', () => {
    // Given/When/Then
    expect(formatProducingSet({ reps: null, weightKg: null, perSide: false, durationSeconds: null, distanceKm: 10 })).toBe('10 km')
  })

  it('should_reportTheEnteredWeight_when_theSetWasPerSide', () => {
    // given / when / then: never doubled — top set and e1RM report the weight as entered (R3)
    expect(formatProducingSet({ reps: 8, weightKg: 40, perSide: true, durationSeconds: null, distanceKm: null })).toBe(
      '40 kg per side × 8',
    )
    expect(formatProducingSet({ reps: 3, weightKg: 95, perSide: false, durationSeconds: null, distanceKm: null })).toBe('95 kg × 3')
  })

  it('should_showWhateverWasMeasured_when_partsAreMissing', () => {
    // given / when / then
    expect(formatProducingSet({ reps: null, weightKg: 95, perSide: false, durationSeconds: null, distanceKm: null })).toBe('95 kg')
    expect(formatProducingSet({ reps: 12, weightKg: null, perSide: false, durationSeconds: null, distanceKm: null })).toBe('12 reps')
    expect(formatProducingSet({ reps: null, weightKg: null, perSide: false, durationSeconds: 90, distanceKm: null })).toBe('1:30')
    expect(formatProducingSet({ reps: null, weightKg: null, perSide: false, durationSeconds: null, distanceKm: null })).toBeNull()
  })
})

describe('chartSummary', () => {
  it('should_useTheCallersNoun_when_summarisingANonSessionSeries', () => {
    // Given
    const points = [
      { date: '2026-09-01', value: 80 },
      { date: '2026-09-22', value: 78.5 },
    ]

    // When/Then
    expect(chartSummary('Weight', points, 'kg', 'measurement')).toBe(
      'Weight over 2 measurements, from 80 kg to 78.5 kg',
    )
    expect(chartSummary('Weight', [], 'kg', 'measurement')).toBe(
      'Weight, no measurements',
    )
  })

  it('should_nameTheMetricSessionsAndEndpoints_when_thereAreSeveralPoints', () => {
    // given
    const points = [
      { date: '2026-07-18', value: 90, sessionId: 's1', changePercent: null },
      { date: '2026-08-01', value: 95, sessionId: 's2', changePercent: 5.56 },
      { date: '2026-08-09', value: 102.5, sessionId: 's3', changePercent: 7.89 },
    ]

    // when / then
    expect(chartSummary('e1RM', points, 'kg')).toBe('e1RM over 3 sessions, from 90 kg to 102.5 kg')
  })

  it('should_readNaturally_when_thereIsOneOrNoPoint', () => {
    // given / when / then
    expect(chartSummary('Time', [{ date: '2026-08-09', value: 90, sessionId: 's1', changePercent: null }], 's')).toBe(
      'Time, 1 session, 1:30',
    )
    expect(chartSummary('Time', [], 's')).toBe('Time, no sessions')
  })
})

describe('unsyncedMessage', () => {
  it('should_agreeInNumber_when_counting', () => {
    // given / when / then
    expect(unsyncedMessage(1)).toBe("1 session on this device isn't synced yet and isn't counted.")
    expect(unsyncedMessage(3)).toBe("3 sessions on this device aren't synced yet and aren't counted.")
  })
})


it.each(['kg', 'lb'] as const)('should_roundChartEstimatesLikeTheVisibleFigure_when_theUnitIs%s', (unit) => {
  const points = [
    { date: '2026-10-01', value: 101.234, sessionId: 'a', changePercent: null },
    { date: '2026-10-02', value: 103.376, sessionId: 'b', changePercent: null },
  ]
  const first = unit === 'kg' ? '101 kg' : '223 lb'
  const last = unit === 'kg' ? '103.5 kg' : '228 lb'
  expect(chartSummary('e1RM', points, 'kg', 'session', unit, true)).toBe(`e1RM over 2 sessions, from ${first} to ${last}`)
  expect(chartSummary('e1RM', points.slice(0, 1), 'kg', 'session', unit, true)).toBe(`e1RM, 1 session, ${first}`)
})

type FormatCase = {
  name: string
  expected: unknown
  value: number
  low: number
  high: number
  unit: string
  weightUnit: WeightUnit
  trend: Trend
  estimate?: boolean
  record: PersonalRecord
  set: ProducingSet
  label: string
  points: ChartPoint[]
  itemNoun?: string
  count: number
}

describe('contract/stats-format.json', () => {
  const cases = JSON.parse(readFileSync(join(import.meta.dirname, '../../../../contract/stats-format.json'), 'utf8')) as Record<string, FormatCase[]>
  const run: Record<string, (c: FormatCase) => unknown> = {
    formatEstimate: (c) => formatEstimate(c.value, c.weightUnit),
    formatEstimateRange: (c) => formatEstimateRange(c.low, c.high, c.weightUnit),
    formatPercent: (c) => formatPercent(c.value),
    formatTrend: (c) => formatTrend(c.trend, c.unit, c.weightUnit, c.estimate),
    formatRecordValue: (c) => formatRecordValue(c.record, c.weightUnit),
    formatProducingSet: (c) => formatProducingSet(c.set, c.weightUnit),
    chartSummary: (c) => chartSummary(c.label, c.points, c.unit, c.itemNoun, c.weightUnit, c.estimate),
    unsyncedMessage: (c) => unsyncedMessage(c.count),
  }

  for (const [key, rule] of Object.entries(run)) {
    it.each(cases[key]!)(`${key}: $name`, (c) => {
      expect(rule(c)).toEqual(c.expected)
    })
  }
})
