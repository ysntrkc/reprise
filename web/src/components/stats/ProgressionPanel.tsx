import { useWeightUnit } from '../../features/units/UnitProvider'
import { Link } from 'react-router'
import { formatIsoDay } from '../../features/stats/dates'
import { formatEstimate, formatPercent, formatTrend, formatValue } from '../../features/stats/format'
import type { Progression } from '../../features/stats/schema'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import ProgressionChart from './ProgressionChart'

const NO_CHANGE = '—'

interface ProgressionPanelProps {
  readonly progression: Progression
  readonly metricLabel: string
  readonly selectedIndex: number
  readonly onSelect: (index: number) => void
  readonly dimmed: boolean
}

/** The selected value, SVG plot and sessions behind it share one selection. */
export default function ProgressionPanel({
  progression,
  metricLabel,
  selectedIndex,
  onSelect,
  dimmed,
}: ProgressionPanelProps) {
  const weightUnit = useWeightUnit()
  const selected = progression.points[selectedIndex]
  const estimate = progression.metric === 'EST_ONE_REP_MAX' && progression.unit === 'kg'
  const show = (kg: number) => estimate ? formatEstimate(kg, weightUnit) : formatValue(kg, progression.unit, weightUnit)
  const value = selected === undefined ? '' : show(selected.value)
  // Newest first, on a copy: the series itself is ordered oldest-first for the chart.
  const rows = [...progression.points].reverse()

  return (
    <section className={dimmed ? 'opacity-60' : undefined}>
      {selected !== undefined && (
        <div data-testid="stats-hero" aria-live="polite" className="mb-4">
          <p className="font-condensed text-[49px] leading-none font-bold tabular-nums text-ink">{value.split(' ')[0]}{' '}<small className="text-xl font-semibold text-ink-dim">{value.split(' ').slice(1).join(' ')}</small></p>
          <p className="text-sm text-ink-dim">
            {formatIsoDay(selected.date)}
            {selected.changePercent !== null && ` · ${formatPercent(selected.changePercent)}`}
          </p>
          {progression.trend !== null && (
            <p className="text-sm text-ink-dim">{formatTrend(progression.trend, progression.unit, weightUnit, estimate)}</p>
          )}
        </div>
      )}

      <ProgressionChart
        points={progression.points}
        unit={progression.unit}
        metricLabel={metricLabel}
        estimate={estimate}
        selectedIndex={selectedIndex}
        onSelect={onSelect}
      />

      <div className="mb-2 mt-6 flex items-center justify-between"><h2 className="text-xs uppercase tracking-widest text-ink-dim">Sessions</h2><span className="font-condensed text-sm text-ink-dim">{rows.length}</span></div>
      <table className="w-full text-sm">
        <thead>
          <tr className="text-left text-xs text-ink-mute">
            <th scope="col" className="font-normal">Date</th>
            <th scope="col" className="font-normal">{metricLabel}</th>
            <th scope="col" className="font-normal">Change</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((point) => (
            <tr key={point.sessionId} className="border-t border-line">
              <td className="py-2">
                <Link
                  to={`/sessions/${point.sessionId}`}
                  className={`${TOUCH_MIN_CLASS} inline-flex items-center`}
                >
                  {formatIsoDay(point.date)}
                </Link>
              </td>
              <td className="py-2 text-right font-condensed text-[17px] font-semibold tabular-nums">{show(point.value)}</td>
              <td className="py-2 text-right text-[13px] tabular-nums text-ink-dim">
                {point.changePercent === null ? NO_CHANGE : formatPercent(point.changePercent)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  )
}
