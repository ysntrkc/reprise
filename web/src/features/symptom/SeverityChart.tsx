import type { SymptomEntryRow } from './model'
import {
  layoutChart,
  type ChartBox,
  type ChartPoint,
  type Padding,
} from '../stats/geometry'
import { useContainerWidth } from '../stats/useContainerWidth'

const CHART_HEIGHT = 190
const CHART_PADDING: Padding = { top: 12, right: 16, bottom: 28, left: 52 }
const MARKER_RADIUS = 4
const LABEL_GAP = 8

export function severityPoints(entries: readonly SymptomEntryRow[]): ChartPoint[] {
  const maxByDate = new Map<string, number>()
  for (const entry of entries) {
    if (entry.deletedAt != null) continue
    const existing = maxByDate.get(entry.occurredOn)
    maxByDate.set(
      entry.occurredOn,
      existing == null ? entry.severity : Math.max(existing, entry.severity),
    )
  }
  const dates = Array.from(maxByDate.keys()).sort((a, b) => a.localeCompare(b))
  return dates.map((date) => ({ date, value: maxByDate.get(date) ?? 0 }))
}

type Props = {
  entries: readonly SymptomEntryRow[]
}

export function SeverityChart({ entries }: Props) {
  const { ref, width } = useContainerWidth<HTMLDivElement>()
  const points = severityPoints(entries)

  if (points.length === 0) {
    return (
      <div ref={ref}>
        <p className='text-sm text-ink-dim'>No symptoms for this region in this range.</p>
      </div>
    )
  }

  const box: ChartBox = { width, height: CHART_HEIGHT, padding: CHART_PADDING }
  const layout = layoutChart(points, box, [0, 10])

  return (
    <div ref={ref}>
      <svg
        role='img'
        aria-label='Symptom severity'
        width={width}
        height={CHART_HEIGHT}
      >
        {layout.yTicks.map((tick) => (
          <g key={tick.value}>
            <line
              x1={layout.plot.left}
              x2={layout.plot.right}
              y1={tick.y}
              y2={tick.y}
              strokeWidth={1}
              className='stroke-line'
            />
            <text
              x={layout.plot.left - LABEL_GAP}
              y={tick.y}
              textAnchor='end'
              dominantBaseline='middle'
              className='fill-ink-mute text-xs tabular-nums'
            >
              {tick.value}
            </text>
          </g>
        ))}

        {layout.xLabels.map((label) => (
          <text
            key={label.label}
            x={label.x}
            y={CHART_HEIGHT - LABEL_GAP}
            textAnchor={label.anchor}
            className='fill-ink-mute text-xs tabular-nums'
          >
            {label.label}
          </text>
        ))}

        {layout.points.length > 1 && (
          <polyline
            points={layout.points.map((plotted) => `${plotted.x},${plotted.y}`).join(' ')}
            fill='none'
            strokeWidth={2}
            strokeLinejoin='round'
            strokeLinecap='round'
            className='stroke-ink'
          />
        )}

        {layout.points.map((plotted) => (
          <circle
            key={plotted.index}
            cx={plotted.x}
            cy={plotted.y}
            r={MARKER_RADIUS}
            strokeWidth={2}
            className='fill-ink stroke-surface'
          />
        ))}
      </svg>
    </div>
  )
}

export default SeverityChart
