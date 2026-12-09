import { useWeightUnit } from '../../features/units/UnitProvider'
import { Link } from 'react-router'
import { formatIsoDay } from '../../features/stats/dates'
import { formatProducingSet, formatRecordValue } from '../../features/stats/format'
import { inRecordOrder, RECORD_LABELS } from '../../features/stats/metrics'
import type { PersonalRecord } from '../../features/stats/schema'
import { TOUCH_MIN_CLASS } from '../ui/touch'

interface RecordListProps {
  readonly records: readonly PersonalRecord[]
  readonly dimmed?: boolean
}

/** Every record this exercise has, each a link to the session that set it. */
export default function RecordList({ records, dimmed = false }: RecordListProps) {
  const weightUnit = useWeightUnit()
  if (records.length === 0) return null

  return (
    <section className={`mt-6 ${dimmed ? 'opacity-60' : ''}`}>
      <h2 className="mb-2 text-xs uppercase tracking-widest text-ink-dim">Records</h2>
      <ul className="-mx-5 border-t border-line">
        {inRecordOrder(records).map((record) => {
          const producing = record.producingSet === null ? null : formatProducingSet(record.producingSet, weightUnit)
          return (
            <li key={record.recordType}>
              <Link
                to={`/sessions/${record.sessionId}`}
                className={`${TOUCH_MIN_CLASS} flex items-center justify-between gap-3 border-b border-line bg-surface px-5 py-4`}
              >
                <span className="flex flex-col">
                  <span className="text-base text-ink">{RECORD_LABELS[record.recordType]}</span>
                  <span className="text-xs text-ink-mute">
                    {formatIsoDay(record.achievedOn)}
                    {producing !== null && ` · ${producing}`}
                  </span>
                </span>
                <span className="font-condensed text-xl font-semibold tabular-nums text-ink">
                  {formatRecordValue(record, weightUnit)}
                </span>
              </Link>
            </li>
          )
        })}
      </ul>
    </section>
  )
}
