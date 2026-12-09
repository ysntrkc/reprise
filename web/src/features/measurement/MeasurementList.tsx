import { useId } from 'react'
import { useWeightUnit } from '../units/UnitProvider'
import { toDisplay } from '../units/units'
import { formatDay, formatIsoDay } from '../stats/dates'
import { formatNumber } from '../stats/format'
import { MEASUREMENT_FIELDS } from './fields'
import type { BodyMeasurement } from './schema'

type Props = {
  items: BodyMeasurement[]
  onEdit: (measurement: BodyMeasurement, trigger: HTMLButtonElement) => void
}

export default function MeasurementList({ items, onEdit }: Props) {
  const descriptionId = useId()
  const unit = useWeightUnit()
  return (
    <ul className="-mx-5 border-t border-line">
      {items.map((measurement) => (
        <li
          key={measurement.id}
          className="border-b border-line"
        >
          <button type="button" aria-label={`Edit measurement from ${formatIsoDay(measurement.measuredOn)}`} aria-describedby={`${descriptionId}-${measurement.id}-values${measurement.note === undefined ? '' : ` ${descriptionId}-${measurement.id}-note`}`} onClick={(event) => onEdit(measurement, event.currentTarget)} className="flex min-h-11 w-full items-start gap-4 bg-surface px-5 py-4 text-left focus-visible:outline-2 focus-visible:outline-accent">
            <span aria-hidden="true" className="grid w-12 shrink-0 font-condensed leading-none">
              <span className="mb-1 text-[11px] font-semibold uppercase tracking-wider text-ink-dim">{formatDay(measurement.measuredOn).split(' ')[0]}</span>
              <span className="text-[31px] font-bold">{Number(measurement.measuredOn.slice(8))}</span>
            </span>
            <div className="flex min-w-0 flex-1 flex-col gap-1">
              <time
                dateTime={measurement.measuredOn}
                className="text-base font-semibold text-ink"
              >
                {formatIsoDay(measurement.measuredOn)}
              </time>
              <p id={`${descriptionId}-${measurement.id}-values`} className="text-[13px] text-ink-dim">
                {MEASUREMENT_FIELDS.flatMap((field) => {
                  const value = measurement[field.key]
                  return value === undefined
                    ? []
                    : [`${field.label} ${field.key === 'weightKg' ? `${formatNumber(toDisplay(value, unit))} ${unit}` : `${formatNumber(value)} ${field.unit}`}`]
                }).join(' · ')}
              </p>
              {measurement.note !== undefined && (
                <p id={`${descriptionId}-${measurement.id}-note`} className="text-[13px] text-ink-dim">{measurement.note}</p>
              )}
            </div>
            <span aria-hidden="true" className="text-xl text-ink-mute">›</span>
          </button>
        </li>
      ))}
    </ul>
  )
}
