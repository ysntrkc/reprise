import { fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ProgressionPoint } from '../../features/stats/schema'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import ProgressionChart from './ProgressionChart'

const point = (date: string, value: number, index: number): ProgressionPoint => ({
  date,
  value,
  sessionId: `session-${index}`,
  changePercent: null,
})

// Three sessions a fortnight apart. At the jsdom fallback width of 360 and the chart's own
// padding (left 52, right 16) the plot runs 52…344, so the points land on 52, 198 and 344.
const POINTS = [point('2026-08-01', 100, 0), point('2026-08-15', 105, 1), point('2026-08-29', 110, 2)]

function renderChart(overrides: Partial<Parameters<typeof ProgressionChart>[0]> = {}) {
  const onSelect = vi.fn()
  const result = render(
    <ProgressionChart
      points={POINTS}
      unit="kg"
      metricLabel="e1RM"
      selectedIndex={null}
      onSelect={onSelect}
      {...overrides}
    />,
  )
  return { ...result, onSelect }
}

/** jsdom has no layout, so the box the click handler measures against has to be stated. */
function stubGeometry(left = 0) {
  vi.spyOn(SVGSVGElement.prototype, 'getBoundingClientRect').mockReturnValue({
    left,
    top: 0,
    right: left + 360,
    bottom: 224,
    width: 360,
    height: 224,
    x: left,
    y: 0,
    toJSON: () => ({}),
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
})

describe('ProgressionChart', () => {
  it('should_drawOneMarkerPerSessionAndOneLine_when_thereAreSeveralPoints', () => {
    // given / when
    const { container } = renderChart()

    // then
    expect(container.querySelectorAll('circle')).toHaveLength(3)
    expect(container.querySelector('polyline')).toBeInTheDocument()
  })

  it('should_drawNoLine_when_thereIsOnlyOnePoint', () => {
    // given / when: a line from a point to itself is a dot drawn twice
    const { container } = renderChart({ points: [POINTS[0] as ProgressionPoint] })

    // then
    expect(container.querySelectorAll('circle')).toHaveLength(1)
    expect(container.querySelector('polyline')).not.toBeInTheDocument()
  })

  it('should_drawNothing_when_thereAreNoPoints', () => {
    // given / when: the empty state is a sentence, not an empty frame with axes (spec §5)
    const { container } = renderChart({ points: [] })

    // then
    expect(container.querySelector('svg')).not.toBeInTheDocument()
  })

  it('should_summariseTheSeries_when_read', () => {
    // given / when: the sessions table is the full textual twin; this is the one-line summary
    renderChart()

    // then
    expect(
      screen.getByRole('img', { name: 'e1RM over 3 sessions, from 100 kg to 110 kg' }),
    ).toBeInTheDocument()
  })

  it('should_selectTheNearestPoint_when_thePlotIsTapped', () => {
    // given: the whole plot is the hit target — a finger cannot be asked to land on an 8px marker
    stubGeometry()
    const { onSelect } = renderChart()

    // when: 210 sits between the second point (198) and the third (344)
    fireEvent.click(screen.getByRole('img'), { clientX: 210 })

    // then
    expect(onSelect).toHaveBeenCalledWith(1)
  })

  it('should_carryTheTouchFloor_when_thePlotCanBeTapped', () => {
    // given / when: the whole focusable plot is the chart's pointer target
    renderChart()

    // then: removing the shared touch-floor class from the SVG must fail this assertion
    const chart = screen.getByRole('img')
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(chart).toHaveClass(token)
    }
  })

  it('should_measureFromTheChartsOwnBox_when_thePageIsScrolledSideways', () => {
    // given: the click carries a viewport x, and the plot does not start at the viewport edge
    stubGeometry(40)
    const { onSelect } = renderChart()

    // when: 250 − 40 = 210, the same tap as above
    fireEvent.click(screen.getByRole('img'), { clientX: 250 })

    // then
    expect(onSelect).toHaveBeenCalledWith(1)
  })

  it('should_moveTheSelection_when_anArrowKeyIsPressed', () => {
    // given / when: the chart is focusable, and nothing here is reachable only by tapping
    const { onSelect } = renderChart({ selectedIndex: 1 })
    fireEvent.keyDown(screen.getByRole('img'), { key: 'ArrowRight' })

    // then
    expect(onSelect).toHaveBeenCalledWith(2)
  })

  it('should_stopAtTheEnds_when_arrowingPastTheLastPoint', () => {
    // given / when
    const { onSelect } = renderChart({ selectedIndex: 2 })
    fireEvent.keyDown(screen.getByRole('img'), { key: 'ArrowRight' })

    // then
    expect(onSelect).toHaveBeenCalledWith(2)
  })

  it('should_markTheSelectedPoint_when_oneIsSelected', () => {
    // given / when: a crosshair, not a floating tooltip — the hero above is the readout, and a
    // tooltip is exactly what the finger doing the tapping covers
    const { container, rerender } = renderChart()
    expect(container.querySelector('[data-testid="crosshair"]')).not.toBeInTheDocument()

    rerender(
      <ProgressionChart
        points={POINTS}
        unit="kg"
        metricLabel="e1RM"
        selectedIndex={1}
        onSelect={vi.fn()}
      />,
    )

    // then
    expect(container.querySelector('[data-testid="crosshair"]')).toBeInTheDocument()
  })

  it('should_dimWithoutAnimating_when_aRefreshIsInFlight', () => {
    // given / when: no skeleton and no layout jump on a refetch; and no transition, because
    // motion only ever answers a user action (UI foundation §5 rule 4)
    renderChart({ dimmed: true })

    // then
    const chart = screen.getByRole('img')
    expect(chart).toHaveClass('opacity-60')
    // `getByRole` types its result as `HTMLElement`; the actual node is an `SVGSVGElement`, whose
    // `className` is an `SVGAnimatedString`, not a plain string.
    expect((chart.className as unknown as SVGAnimatedString).baseVal).not.toContain('transition')
  })

  it('should_labelEveryAxisTickWithoutAPlateColour_when_drawn', () => {
    // given / when: every colour is a chrome token, so all presets including Okabe work unchanged
    const { container } = renderChart()

    // then
    expect(screen.getByText('100')).toBeInTheDocument()
    expect(screen.getByText('1 Aug 2026')).toBeInTheDocument()
    expect(screen.getByText('29 Aug 2026')).toBeInTheDocument()
    expect(container.innerHTML).not.toMatch(/#[0-9a-f]{3,8}\b|rgb\(/i)
  })
})

it('should_selectWhileDraggingAndStopOnReleaseOrCancel_when_thePointerMovesAcrossTheChart', () => {
  vi.stubGlobal('PointerEvent', MouseEvent)
  stubGeometry()
  const { onSelect } = renderChart()
  const chart = screen.getByRole('img')
  fireEvent.pointerDown(chart, { clientX: 52, buttons: 1 })
  expect(onSelect).toHaveBeenLastCalledWith(0)
  fireEvent.pointerMove(chart, { clientX: 210, buttons: 1 })
  expect(onSelect).toHaveBeenLastCalledWith(1)
  fireEvent.pointerUp(chart, { clientX: 344 })
  onSelect.mockClear()
  fireEvent.pointerMove(chart, { clientX: 344 })
  expect(onSelect).not.toHaveBeenCalled()
  fireEvent.pointerDown(chart, { clientX: 52, buttons: 1 })
  fireEvent.pointerCancel(chart)
  onSelect.mockClear()
  fireEvent.pointerMove(chart, { clientX: 344, buttons: 1 })
  expect(onSelect).not.toHaveBeenCalled()
  expect(chart).toHaveClass('touch-pan-y')
  vi.unstubAllGlobals()
})
it('should_useAccentOnlyForTheSelectedMarker_when_aPointIsSelected', () => {
  const { container } = renderChart({ selectedIndex: 1 })
  const markers = container.querySelectorAll('circle')
  expect(markers[1]).toHaveClass('fill-accent')
  expect(markers[0]).toHaveClass('fill-ink')
  expect(container.querySelector('polyline')).toHaveClass('stroke-ink')
})
