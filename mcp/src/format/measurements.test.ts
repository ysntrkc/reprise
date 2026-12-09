import { describe, expect, it } from 'vitest'
import { formatMeasurementPage } from './measurements.js'

describe('formatMeasurementPage', () => {
  it('should_say_none_when_empty', () => {
    // Given / When / Then
    expect(formatMeasurementPage({ items: [], hasMore: false })).toBe('No body measurements found.')
  })

  it('should_render_units_and_skip_absent_fields_when_populated', () => {
    // Given
    const t = formatMeasurementPage({
      items: [{ id: 'm1', measuredOn: '2026-09-01', weightKg: 80.5, bodyFatPercent: 15, waistCm: 82, note: 'morning' }, { id: 'm2', measuredOn: '2026-09-02' }],
      nextCursor: 'MC', hasMore: true,
    })
    // Then
    expect(t).toContain('m1')
    expect(t).toContain('80.5 kg')
    expect(t).toContain('15%')
    expect(t).toContain('82 cm')
    expect(t).toContain('morning')
    expect(t).not.toContain('chest')
    expect(t).toContain('cursor: "MC"')
    expect(t).not.toContain('undefined')
    expect(t).not.toContain('null')
    expect(t).not.toContain('{')
  })
})
