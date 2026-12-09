import { render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { describe, expect, it, vi } from 'vitest'
import type { Progression } from '../../features/stats/schema'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import ProgressionPanel from './ProgressionPanel'

const PROGRESSION: Progression = {
  exerciseId: '018f0000-0000-7000-8000-0000000000a1',
  exerciseName: 'Deadlift',
  metric: 'EST_ONE_REP_MAX',
  unit: 'kg',
  points: [
    { date: '2026-08-01', value: 100, sessionId: 'session-1', changePercent: null },
    { date: '2026-08-15', value: 110, sessionId: 'session-2', changePercent: 10 },
  ],
  trend: { direction: 'UP', totalChange: 10, totalChangePercent: 10 },
}

const renderPanel = (overrides: Partial<Parameters<typeof ProgressionPanel>[0]> = {}) =>
  render(
    <MemoryRouter>
      <ProgressionPanel
        progression={PROGRESSION}
        metricLabel="e1RM"
        selectedIndex={1}
        onSelect={vi.fn()}
        dimmed={false}
        {...overrides}
      />
    </MemoryRouter>,
  )

describe('ProgressionPanel', () => {
  it('should_readOutTheSelectedPoint_when_oneIsSelected', () => {
    // given / when: the hero is the chart's readout — no floating tooltip for a finger to cover
    renderPanel()

    // then: scoped to the hero itself — the same value and date also appear in the sessions
    // table, which is the chart's deliberate "complete textual twin" (spec §5), so an
    // unscoped query would be under-specified about which of the two it means.
    const hero = within(screen.getByTestId('stats-hero'))
    expect(screen.getByTestId('stats-hero')).toHaveTextContent('110 kg')
    expect(hero.getByText(/15 Aug 2026/)).toBeInTheDocument()
  })

  it('should_roundAnEstimatedMax_but_notAMeasuredTopSet', () => {
    // given: the same 116.67 kg point, once as an estimate and once as a measured top set
    const point = { date: '2026-08-15', value: 116.67, sessionId: 'session-2', changePercent: null }
    const { unmount } = renderPanel({ progression: { ...PROGRESSION, points: [point], trend: null }, selectedIndex: 0 })

    // then
    expect(screen.getByTestId('stats-hero')).toHaveTextContent('116.5 kg')
    expect(screen.getByRole('table')).toHaveTextContent('116.5 kg')
    expect(screen.getByRole('img')).toHaveAccessibleName('e1RM, 1 session, 116.5 kg')
    unmount()

    // when
    renderPanel({ progression: { ...PROGRESSION, metric: 'TOP_SET_WEIGHT', points: [point], trend: null }, selectedIndex: 0 })

    // then
    expect(screen.getByTestId('stats-hero')).toHaveTextContent('116.67 kg')
    expect(screen.getByRole('img')).toHaveAccessibleName('e1RM, 1 session, 116.67 kg')
  })

  it('should_readOutAnEarlierPoint_when_theSelectionMoves', () => {
    // given / when
    renderPanel({ selectedIndex: 0 })

    // then
    expect(screen.getByTestId('stats-hero')).toHaveTextContent('100 kg')
  })

  it('should_labelTheTrendAsOverRange_when_theServerSentOne', () => {
    // given / when: changePercent and trend are computed inside the requested range, so the
    // sentence has to say which range it means (spec S3)
    renderPanel()

    // then
    expect(
      within(screen.getByTestId('stats-hero')).getByText('+10 kg (+10 %) over range'),
    ).toBeInTheDocument()
  })

  it('should_omitTheTrend_when_thereIsNone', () => {
    // given / when: fewer than two points — the server sends no trend, and neither does this
    renderPanel({ progression: { ...PROGRESSION, trend: null } })

    // then
    expect(
      within(screen.getByTestId('stats-hero')).queryByText(/over range/),
    ).not.toBeInTheDocument()
  })

  it('should_listTheSessionsNewestFirst_when_rendered', () => {
    // given / when: the table is the chart's complete textual twin
    renderPanel()

    // then
    const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1)
    expect(rows[0]).toHaveTextContent('15 Aug 2026')
    expect(rows[1]).toHaveTextContent('1 Aug 2026')
  })

  it('should_linkEachSessionToItsOwnScreen_when_rendered', () => {
    // given / when
    renderPanel()

    // then
    expect(screen.getByRole('link', { name: '15 Aug 2026' })).toHaveAttribute(
      'href',
      '/sessions/session-2',
    )
  })

  it('should_showAPlainSignedPercentage_when_aPointHasAChange', () => {
    // given / when: no colour anywhere — an up-is-good rule is false for some of these metrics
    const { container } = renderPanel()

    // then
    const rows = within(screen.getByRole('table')).getAllByRole('row').slice(1)
    const newestCells = within(rows[0] as HTMLElement).getAllByRole('cell')
    expect(newestCells[2]).toHaveTextContent('+10 %')
    expect(container.innerHTML).not.toMatch(/text-(green|red|warn)/)
  })

  it('should_carryTheTouchFloor_when_aSessionLinkIsRendered', () => {
    // given / when: a row is dense text, but it is still a tap target held one-handed
    renderPanel()

    // then
    const link = screen.getByRole('link', { name: '15 Aug 2026' })
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(link).toHaveClass(token)
    }
  })
})
