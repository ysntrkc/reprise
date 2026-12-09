import { useWeightUnit } from '../../features/units/UnitProvider'
import { toDisplay } from '../../features/units/units'
import { useRef, type KeyboardEvent, type MouseEvent } from 'react'
import { chartSummary, formatNumber } from '../../features/stats/format'
import {
  layoutChart,
  nearestIndex,
  type ChartBox,
  type ChartPoint,
  type Padding,
} from '../../features/stats/geometry'
import { useContainerWidth } from '../../features/stats/useContainerWidth'
import { TOUCH_MIN_CLASS } from '../ui/touch'

/** Fixed, and inclusive of the x-axis band: labels are never clipped into a nested scroll. */
export const CHART_HEIGHT = 224
/** Left pays for a five-character value label, bottom for the date band. */
export const CHART_PADDING: Padding = { top: 12, right: 16, bottom: 28, left: 52 }
const MARKER_RADIUS = 4
const LABEL_GAP = 8

interface ProgressionChartProps {
  readonly points: readonly ChartPoint[]
  readonly unit: string
  readonly metricLabel: string
  readonly itemNoun?: string
  readonly selectedIndex: number | null
  readonly onSelect: (index: number) => void
  readonly dimmed?: boolean
  readonly estimate?: boolean
}

/**
 * Draws what `geometry.ts` returns and computes nothing itself (spec §5).
 *
 * Hand-drawn rather than a charting library: this is one form — a single series over time — and a
 * library would add itself and its dependencies to the precached offline shell for that one form,
 * then have to be argued out of its own touch handling and its own colours.
 */
export default function ProgressionChart({
  points,
  unit,
  metricLabel,
  itemNoun = 'session',
  selectedIndex,
  onSelect,
  dimmed = false,
  estimate = false,
}: ProgressionChartProps) {
  const weightUnit = useWeightUnit()
  const displayPoints = unit === 'kg' ? points.map((point) => ({ ...point, value: toDisplay(point.value, weightUnit) })) : points
  const { ref, width } = useContainerWidth<HTMLDivElement>()
  const dragging = useRef(false)
  const svg = useRef<SVGSVGElement | null>(null)
  const box: ChartBox = { width, height: CHART_HEIGHT, padding: CHART_PADDING }
  const layout = layoutChart(displayPoints, box)

  const select = (event: MouseEvent<SVGSVGElement>) => {
    const element = svg.current
    if (element === null) return
    // The whole plot is the hit target. Deliberately no `touch-action: none`: that would stop the
    // page scrolling whenever a thumb happened to start on the chart.
    const index = nearestIndex(layout, event.clientX - element.getBoundingClientRect().left)
    if (index !== null) onSelect(index)
  }

  const onKeyDown = (event: KeyboardEvent<SVGSVGElement>) => {
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return
    event.preventDefault()
    const from = selectedIndex ?? points.length - 1
    onSelect(Math.min(points.length - 1, Math.max(0, from + (event.key === 'ArrowLeft' ? -1 : 1))))
  }

  // The container is still rendered so the width observer keeps its element across an empty range.
  if (points.length === 0) return <div ref={ref} />

  const selected = selectedIndex === null ? undefined : layout.points[selectedIndex]

  return (
    <div ref={ref}>
      <svg
        ref={svg}
        role="img"
        aria-label={chartSummary(metricLabel, points, unit, itemNoun, weightUnit, estimate)}
        // Focusable so the selection is reachable without a pointer; the associated data table below is
        // the complete textual equivalent either way.
        tabIndex={0}
        width={width}
        height={CHART_HEIGHT}
        onClick={select}
        onPointerDown={(event) => {
          if (event.button !== 0) return
          dragging.current = true
          event.currentTarget.setPointerCapture?.(event.pointerId)
          select(event)
        }}
        onPointerMove={(event) => { if (dragging.current) select(event) }}
        onPointerUp={() => { dragging.current = false }}
        onPointerCancel={() => { dragging.current = false }}
        onLostPointerCapture={() => { dragging.current = false }}
        onKeyDown={onKeyDown}
        className={`${TOUCH_MIN_CLASS} touch-pan-y ${dimmed ? 'opacity-60' : ''}`}
      >
        {layout.yTicks.map((tick) => (
          <g key={tick.value}>
            <line
              x1={layout.plot.left}
              x2={layout.plot.right}
              y1={tick.y}
              y2={tick.y}
              strokeWidth={1}
              className="stroke-line"
            />
            <text
              x={layout.plot.left - LABEL_GAP}
              y={tick.y}
              textAnchor="end"
              dominantBaseline="middle"
              className="fill-ink-mute text-xs tabular-nums"
            >
              {formatNumber(tick.value)}
            </text>
          </g>
        ))}

        {layout.xLabels.map((label) => (
          <text
            key={label.label}
            x={label.x}
            y={CHART_HEIGHT - LABEL_GAP}
            textAnchor={label.anchor}
            className="fill-ink-mute text-xs tabular-nums"
          >
            {label.label}
          </text>
        ))}

        {selected !== undefined && (
          <line
            data-testid="crosshair"
            x1={selected.x}
            x2={selected.x}
            y1={layout.plot.top}
            y2={layout.plot.bottom}
            strokeWidth={1}
            className="stroke-line"
          />
        )}

        {/* One point is a marker and nothing else. No area fill anywhere: a fill implies a
            baseline, and this axis is not zero-based. */}
        {layout.points.length > 1 && (
          <polyline
            points={layout.points.map((plotted) => `${plotted.x},${plotted.y}`).join(' ')}
            fill="none"
            strokeWidth={2}
            strokeLinejoin="round"
            strokeLinecap="round"
            className="stroke-ink"
          />
        )}

        {layout.points.map((plotted) => (
          <circle
            key={plotted.index}
            cx={plotted.x}
            cy={plotted.y}
            r={MARKER_RADIUS}
            strokeWidth={2}
            className={`${plotted.index === selectedIndex ? 'fill-accent' : 'fill-ink'} stroke-surface`}
          />
        ))}
      </svg>
    </div>
  )
}
