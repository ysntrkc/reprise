import { useWeightUnit } from '../units/UnitProvider'
import { useState } from 'react'
import ProgressionChart from '../../components/stats/ProgressionChart'
import { StaleNotice } from '../../components/stats/StatsNotices'
import Button from '../../components/ui/Button'
import Skeleton from '../../components/ui/Skeleton'
import { formatIsoDay } from '../stats/dates'
import { formatValue } from '../stats/format'
import { useStatsView } from '../stats/status'
import { MEASUREMENT_FIELDS, fieldByKey, type MeasurementFieldKey } from './fields'
import { useMeasurementSeries } from './queries'

export default function MeasurementChart() {
  const unit = useWeightUnit()
  const [field, setField] = useState<MeasurementFieldKey>('weightKg')
  const [selectedIndex, setSelectedIndex] = useState<number | null>(null)
  const series = useMeasurementSeries(field)
  const state = useStatsView(series)
  const definition = fieldByKey(field)
  const data = state.kind === 'ready' ? state.data : undefined
  const index = data === undefined ? null : Math.min(selectedIndex ?? data.points.length - 1, data.points.length - 1)
  const selected = index === null ? undefined : data?.points[index]
  const value = selected === undefined || data === undefined ? '' : formatValue(selected.value, data.unit, unit)

  return (
    <section className="mb-6">
      <h2 className="mb-2 text-xs uppercase tracking-widest text-ink-dim">Trend</h2>
      <div role="group" aria-label="Measurement field" className="mb-4 flex flex-wrap gap-2">
        {MEASUREMENT_FIELDS.map((candidate) => (
          <Button key={candidate.key} variant="secondary" aria-pressed={field === candidate.key}
            className={field === candidate.key ? 'border-accent bg-accent-tint text-ink' : 'text-ink-dim'}
            onClick={() => { setField(candidate.key); setSelectedIndex(null) }}>
            {candidate.label}
          </Button>
        ))}
      </div>
      {state.kind === 'loading' && <Skeleton label="Loading measurement trend" rows={2} />}
      {state.kind === 'needs-connection' && <p className="border border-line bg-surface p-3 text-sm text-ink-dim">Measurements need a connection.</p>}
      {state.kind === 'failed' && <p role="alert" className="mt-2 text-sm text-warn">{series.error?.message}</p>}
      {state.kind === 'ready' && state.staleSince !== null && <StaleNotice since={state.staleSince} failed={state.refreshFailed} onRetry={() => void series.refetch()} />}
      <div className={state.kind === 'ready' && state.refreshing ? 'opacity-60' : undefined}>
        {selected !== undefined && data !== undefined && data.points.length >= 2 && (
          <div className="mb-3">
            <p data-testid="measurement-hero" aria-live="polite" className="font-condensed text-[49px] leading-none font-bold tabular-nums">{value.split(' ')[0]}{' '}<small className="text-xl font-semibold text-ink-dim">{value.split(' ').slice(1).join(' ')}</small></p>
            <p className="mt-2 text-sm text-ink-dim">{definition.label} · {formatIsoDay(selected.date)}</p>
          </div>
        )}
        {data !== undefined && data.points.length < 2 && <p className="mt-2 text-sm text-ink-dim">Add another value to see a trend.</p>}
        {data !== undefined && data.points.length >= 2 && <ProgressionChart points={data.points} unit={data.unit} metricLabel={definition.label} itemNoun="measurement" selectedIndex={index} onSelect={setSelectedIndex} />}
      </div>
    </section>
  )
}
