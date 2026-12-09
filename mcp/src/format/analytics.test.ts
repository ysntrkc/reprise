import { describe, expect, it } from 'vitest'
import { formatPersonalRecords, formatProgression } from './analytics.js'

const E = '0199aaaa-0000-7000-8000-0000000000ee'
const JUDGE = /\b(good|bad|improv\w*|declin\w*|great|worse|better)\b/i

function clean(t: string) {
  expect(t).not.toContain('undefined')
  expect(t).not.toContain('null')
  expect(t).not.toContain('{')
  expect(t).not.toMatch(JUDGE)
}

describe('formatProgression', () => {
  it('should_use_response_unit_and_show_change_percent_when_points', () => {
    // Given
    const t = formatProgression({
      exerciseId: E, exerciseName: 'Bench', metric: 'EST_ONE_REP_MAX', unit: 'lb',
      points: [{ date: '2026-09-01', value: 100, sessionId: 's1' }, { date: '2026-09-08', value: 105, sessionId: 's2', changePercent: 5 }],
      trend: { direction: 'UP', totalChange: 5, totalChangePercent: 5 },
    })
    // Then
    expect(t).toContain('Bench')
    expect(t).toContain('EST_ONE_REP_MAX')
    expect(t).toContain('2026-09-08: 105 lb')
    expect(t).toContain('5%')
    expect(t).toContain('UP')
    expect(t).not.toContain('kg')
    clean(t)
  })

  it('should_omit_trend_when_absent', () => {
    // Given / When
    const t = formatProgression({ exerciseId: E, metric: 'TOTAL_VOLUME', unit: 'kg', points: [{ date: '2026-09-01', value: 900 }] })
    // Then
    expect(t).not.toMatch(/trend/i)
    clean(t)
  })

  it('should_say_no_data_when_no_points', () => {
    // Given / When
    const t = formatProgression({ exerciseId: E, exerciseName: 'Bench', metric: 'TOP_SET_WEIGHT', unit: 'kg', points: [] })
    // Then
    expect(t).toMatch(/no data points/i)
    clean(t)
  })
})

describe('formatPersonalRecords', () => {
  it('should_say_none_when_empty', () => {
    // Given / When / Then
    expect(formatPersonalRecords({ items: [] })).toBe('No personal records found.')
  })

  it('should_show_producing_set_when_present', () => {
    // Given
    const t = formatPersonalRecords({
      items: [
        { exerciseId: E, exerciseName: 'Bench', recordType: 'MAX_WEIGHT', value: 100, unit: 'kg', achievedOn: '2026-09-01', sessionId: 's1', producingSet: { reps: 3, weightKg: 100, perSide: false } },
        { exerciseId: E, exerciseName: 'Run', recordType: 'MAX_DISTANCE', value: 10, unit: 'km', producingSet: { durationSeconds: 3000, distanceKm: 10 } },
      ],
    })
    // Then
    expect(t).toContain('MAX_WEIGHT')
    expect(t).toContain('100 kg')
    expect(t).toContain('2026-09-01')
    expect(t).toContain('3 x 100 kg')
    expect(t).toContain('10 km')
    expect(t).toContain('3000 s')
    clean(t)
  })
})
