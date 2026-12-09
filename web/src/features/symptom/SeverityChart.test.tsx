import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { formatIsoDay } from '../stats/dates'
import type { SymptomEntryRow } from './model'
import { SeverityChart, severityPoints } from './SeverityChart'

let entrySequence = 1

function createEntry(overrides: Partial<SymptomEntryRow> = {}): SymptomEntryRow {
  const idSuffix = String(entrySequence++).padStart(12, '0')
  const occurredOn = overrides.occurredOn ?? '2026-09-27'
  return {
    id: `018f0000-0000-7000-8000-${idSuffix}`,
    occurredOn,
    bodyRegion: 'KNEE_LEFT',
    severity: 5,
    description: undefined,
    relatedSessionId: undefined,
    relatedExerciseId: undefined,
    customExerciseName: undefined,
    issueId: undefined,
    version: 1,
    updatedAt: `${occurredOn}T10:00:00Z`,
    deletedAt: undefined,
    ...overrides,
  }
}

describe('severityPoints', () => {
  it('should_keepHighestSeverityPerDayAndSortChronologically_when_givenEntries', () => {
    // given
    const entries = [
      createEntry({ occurredOn: '2026-09-27', severity: 10 }),
      createEntry({ occurredOn: '2026-09-27', severity: 0 }),
      createEntry({ occurredOn: '2026-09-26', severity: 4 }),
    ]

    // when
    const points = severityPoints(entries)

    // then
    expect(points).toEqual([
      { date: '2026-09-26', value: 4 },
      { date: '2026-09-27', value: 10 },
    ])
  })

  it('should_ignoreDeletedEntries_when_mapping', () => {
    // given
    const entries = [
      createEntry({ occurredOn: '2026-09-26', severity: 4 }),
      createEntry({
        occurredOn: '2026-09-27',
        severity: 10,
        deletedAt: '2026-09-27T12:00:00Z',
      }),
    ]

    // when
    const points = severityPoints(entries)

    // then
    expect(points).toEqual([{ date: '2026-09-26', value: 4 }])
  })
})

describe('SeverityChart', () => {
  it('should_keepTheHighestDailySeverityAndFixedAxis_when_entriesShareADay', () => {
    // given
    const entries = [
      createEntry({ occurredOn: '2026-09-27', severity: 10 }),
      createEntry({ occurredOn: '2026-09-27', severity: 0 }),
      createEntry({ occurredOn: '2026-09-26', severity: 4 }),
    ]

    // when
    const { container } = render(<SeverityChart entries={entries} />)

    // then
    const circles = container.querySelectorAll('circle')
    expect(circles).toHaveLength(2)
    const cyValues = Array.from(circles).map((c) => Number(c.getAttribute('cy')))
    expect(cyValues).toContain(12)
    expect(screen.getByRole('img', { name: /severity/i })).toBeInTheDocument()
    expect(screen.getByText('0')).toBeInTheDocument()
    expect(screen.getByText('10')).toBeInTheDocument()
  })

  it('should_showEmptyMessage_when_thereAreNoEntries', () => {
    // given / when
    const { container } = render(<SeverityChart entries={[]} />)

    // then
    expect(screen.getByText('No symptoms for this region in this range.')).toBeInTheDocument()
    expect(container.querySelector('svg')).not.toBeInTheDocument()
  })

  it('should_drawOneCircleAndNoPolyline_when_thereIsOnlyOneDay', () => {
    // given
    const entries = [createEntry({ occurredOn: '2026-09-27', severity: 5 })]

    // when
    const { container } = render(<SeverityChart entries={entries} />)

    // then
    expect(container.querySelectorAll('circle')).toHaveLength(1)
    expect(container.querySelector('polyline')).not.toBeInTheDocument()
  })

  it('should_drawPolyline_when_thereAreMultipleDays', () => {
    // given
    const entries = [
      createEntry({ occurredOn: '2026-09-26', severity: 4 }),
      createEntry({ occurredOn: '2026-09-27', severity: 7 }),
    ]

    // when
    const { container } = render(<SeverityChart entries={entries} />)

    // then
    expect(container.querySelectorAll('circle')).toHaveLength(2)
    expect(container.querySelector('polyline')).toBeInTheDocument()
  })

  it('should_formatDateLabelsUsingFormatIsoDay_when_rendered', () => {
    // given
    const day1 = '2026-09-20'
    const day2 = '2026-09-27'
    const entries = [
      createEntry({ occurredOn: day1, severity: 2 }),
      createEntry({ occurredOn: day2, severity: 6 }),
    ]

    // when
    render(<SeverityChart entries={entries} />)

    // then
    expect(screen.getByText(formatIsoDay(day1))).toBeInTheDocument()
    expect(screen.getByText(formatIsoDay(day2))).toBeInTheDocument()
  })
})

describe('contract/symptom-diary.json', () => {
  const { severityPoints: cases } = JSON.parse(readFileSync(
    join(import.meta.dirname, '../../../../contract/symptom-diary.json'), 'utf8',
  )) as { severityPoints: { name: string; entries: SymptomEntryRow[]; expected: unknown }[] }

  it.each(cases)('severityPoints: $name', ({ entries, expected }) => {
    // When / Then
    expect(severityPoints(entries)).toStrictEqual(expected)
  })
})
