import { METRIC_LABELS } from '../../features/stats/metrics'
import type { MetricType } from '../../features/stats/schema'
import Button from '../ui/Button'

interface MetricSwitchProps {
  readonly offered: readonly MetricType[]
  readonly metric: MetricType
  readonly onChange: (metric: MetricType) => void
}

/**
 * The metrics this exercise has a record for, and therefore a non-empty series under (spec §4.2).
 * Fewer than two is not a choice, and a control with nothing to switch to is noise on a phone.
 */
export default function MetricSwitch({ offered, metric, onChange }: MetricSwitchProps) {
  if (offered.length < 2) return null

  return (
    <div role="group" aria-label="Metric" className="mb-4 flex flex-wrap gap-2">
      {offered.map((option) => (
        <Button
          key={option}
          variant="secondary"
          className={option === metric ? 'border-accent bg-accent-tint text-ink' : 'border-line text-ink-dim'}
          aria-pressed={option === metric}
          onClick={() => onChange(option)}
        >
          {METRIC_LABELS[option]}
        </Button>
      ))}
    </div>
  )
}
