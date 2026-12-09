import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'
import type { PersonalRecord } from '../../features/stats/schema'
import RecordList from './RecordList'

const record = (overrides: Partial<PersonalRecord>): PersonalRecord => ({
  exerciseId: '018f0000-0000-7000-8000-0000000000a1',
  exerciseName: 'Deadlift',
  recordType: 'EST_1RM',
  value: 180,
  unit: 'kg',
  achievedOn: '2026-08-01',
  sessionId: 'session-1',
  producingSet: null,
  ...overrides,
})

const renderList = (records: PersonalRecord[]) =>
  render(
    <MemoryRouter>
      <RecordList records={records} />
    </MemoryRouter>,
  )

describe('RecordList', () => {
  it('should_renderNothing_when_thereAreNoRecords', () => {
    // given / when
    const { container } = renderList([])

    // then
    expect(container).toBeEmptyDOMElement()
  })

  it('should_roundTheEstimateButNotTheMeasuredWeight_when_bothAreListed', () => {
    // given / when
    renderList([record({ recordType: 'EST_1RM', value: 116.67 }), record({ recordType: 'MAX_WEIGHT', value: 116.67 })])

    // then
    const items = screen.getAllByRole('listitem').map((item) => item.textContent)
    expect(items[0]).toContain('116.5 kg')
    expect(items[1]).toContain('116.67 kg')
  })

  it('should_listEveryRecordInPriorityOrder_when_thereAreSeveral', () => {
    // given / when
    renderList([
      record({ recordType: 'MAX_REPS', value: 12, unit: 'reps' }),
      record({ recordType: 'EST_1RM', value: 180 }),
    ])

    // then
    expect(screen.getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      expect.stringContaining('e1RM'),
      expect.stringContaining('Reps'),
    ])
  })

  it('should_showTheProducingSet_when_theServerNamedOne', () => {
    // given / when
    renderList([record({ producingSet: { reps: 3, weightKg: 95, perSide: false, durationSeconds: null, distanceKm: null } })])

    // then
    expect(screen.getByText(/95 kg × 3/)).toBeInTheDocument()
  })

  it('should_labelAPerSideSetWithoutDoublingIt_when_theSetWasLoadedPerSide', () => {
    // given / when: TOP_SET_WEIGHT and e1RM report the weight as entered (sub-project 9 R3), and
    // the display must not look doubled either
    renderList([
      record({
        recordType: 'MAX_WEIGHT',
        value: 40,
        producingSet: { reps: 8, weightKg: 40, perSide: true, durationSeconds: null, distanceKm: null },
      }),
    ])

    // then
    expect(screen.getByText(/40 kg per side × 8/)).toBeInTheDocument()
  })

  it('should_showNoProducingSet_when_theRecordHasNone', () => {
    // given / when: MAX_VOLUME is a whole session's arithmetic, not one set
    renderList([record({ recordType: 'MAX_VOLUME', value: 5400, producingSet: null })])

    // then
    expect(screen.getByText('5,400 kg')).toBeInTheDocument()
    expect(screen.getByText(/1 Aug 2026/)).toBeInTheDocument()
  })

  it('should_linkEachRecordToItsSession_when_rendered', () => {
    // given / when
    renderList([record({ sessionId: 'session-9' })])

    // then
    expect(screen.getByRole('link')).toHaveAttribute('href', '/sessions/session-9')
  })
})
