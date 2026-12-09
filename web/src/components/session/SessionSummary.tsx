import { useId, useRef, type RefObject } from 'react'
import { createPortal } from 'react-dom'
import type { summarise } from '../../features/session/summary'
import type { SessionDraft } from '../../features/session/types'
import { formatRecordValue } from '../../features/session/recordFormat'
import { formatDayMonth } from '../../features/stats/dates'
import { RECORD_LABELS } from '../../features/stats/metrics'
import { formatDuration, formatNumber } from '../../features/stats/format'
import { formatDuration as formatSessionDuration } from '../../features/session/history'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatTonnage, toDisplay } from '../../features/units/units'
import { useModalDialog } from '../ui/useModalDialog'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type Props = {
  session: SessionDraft
  summary: ReturnType<typeof summarise>
  title: string
  placeName: string | null
  exerciseName: (id: string) => string
  returnFocus: RefObject<HTMLElement | null>
  onDone: () => void
  onSaveAsRoutine: (button: HTMLButtonElement) => void
}

const time = (date: string) => new Date(date).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' })
const sectionClass = 'mt-6 mb-3 flex items-center justify-between text-xs uppercase tracking-widest text-ink-dim'

export default function SessionSummary({ session, summary, title, placeName, exerciseName, returnFocus, onDone, onSaveAsRoutine }: Props) {
  const unit = useWeightUnit()
  const titleId = useId()
  const dialog = useRef<HTMLDivElement>(null)
  const onKeyDown = useModalDialog(dialog, { onClose: onDone, returnFocus, initialFocus: '[data-summary-title]' })
  return createPortal(<div ref={dialog} role="dialog" aria-modal="true" aria-labelledby={titleId}
    onKeyDown={onKeyDown} className="fixed inset-0 z-50 flex flex-col bg-ground text-ink">
    <div className="flex-1 overflow-y-auto px-5 pt-6 pb-6">
      <header className="mb-6">
        <p className="text-xs uppercase tracking-widest text-ink-dim">Session complete</p>
        <h2 id={titleId} tabIndex={0} data-summary-title className="mt-2 font-condensed text-4xl font-semibold">{title}</h2>
        <p className="mt-2 text-sm text-ink-dim">
          {new Date(`${session.performedOn}T12:00:00`).toLocaleDateString('en-GB', { weekday: 'short', day: 'numeric', month: 'short' })}
          {placeName == null ? '' : ` · ${placeName}`}
          {session.startedAt == null || session.completedAt == null ? '' : ` · ${time(session.startedAt)}–${time(session.completedAt)}`}
        </p>
      </header>
      <dl className="grid grid-cols-3 border-y border-line py-4">
        {[
          ['Time', formatSessionDuration(summary.durationSeconds) ?? '—'],
          ['Sets', String(summary.workingSets)],
          ['Volume', formatTonnage(summary.volumeKg, unit)],
        ].map(([label, value]) => <div key={label} className="border-r border-line px-3 first:pl-0 last:border-0">
          <dt className="text-xs uppercase tracking-widest text-ink-dim">{label}</dt>
          <dd className="mt-1 font-condensed text-3xl tabular-nums">{value}</dd>
        </div>)}
      </dl>
      <p className="mt-2 text-sm text-ink-dim">Warm-ups are not counted.</p>
      <div className={sectionClass}><h3>Records</h3>{summary.records.length > 0 && <span>{summary.records.length}</span>}</div>
      {summary.records.length === 0 ? <p className="text-sm text-ink-dim">No new records this time.</p>
        : <ul>{summary.records.map((hit) => <li key={hit.exerciseId} className="grid grid-cols-[1fr_auto] gap-x-3 border-b border-line py-3">
          <span className="font-semibold">{exerciseName(hit.exerciseId)}</span>
          <span className="row-span-2 self-center font-condensed text-2xl tabular-nums">{formatRecordValue(hit, unit)}</span>
          <span className="text-sm text-ink-dim">{RECORD_LABELS[hit.type]} · was {formatRecordValue({ ...hit, value: hit.previous }, unit)}{hit.also.length === 0 ? '' : ` · also ${hit.also.map((type) => RECORD_LABELS[type]).join(', ')}`}</span>
        </li>)}</ul>}
      {summary.versusLast != null && (summary.previousPerformedOn == null || summary.versusLast.length > 0) && <>
        <h3 className={sectionClass}>{summary.previousPerformedOn == null ? 'Against last time' : `Against ${title} · ${formatDayMonth(summary.previousPerformedOn)}`}</h3>
        {summary.previousPerformedOn == null ? <p className="text-sm text-ink-dim">Your first {title}. Next time you’ll see how it compares.</p>
          : <ul>{summary.versusLast.map((comparison) => {
            const best = comparison.best
            const figure = best.weightKg != null
              ? `Best set ${formatNumber(toDisplay(best.weightKg, unit))}${best.reps == null ? '' : ` × ${best.reps}`}`
              : best.reps != null ? `Best set ${best.reps} reps`
              : best.durationSeconds == null ? null : `Longest hold ${formatDuration(best.durationSeconds)}`
            return <li key={comparison.exerciseId} className="grid grid-cols-[1fr_auto] gap-x-3 border-b border-line py-3">
              <span className="font-semibold">{exerciseName(comparison.exerciseId)}</span>
              <span className={`row-span-2 self-center font-condensed text-2xl tabular-nums ${comparison.change === 'Same' ? 'text-ink-dim' : ''}`}>{comparison.change}</span>
              {figure != null && <span className="text-sm text-ink-dim">{figure}</span>}
            </li>
          })}</ul>}
      </>}
    </div>
    <footer className="grid gap-2 border-t border-line bg-surface px-5 pt-3 pb-[max(12px,env(safe-area-inset-bottom))]">
      <button type="button" onClick={(event) => onSaveAsRoutine(event.currentTarget)} className={`${TOUCH_MIN_CLASS} w-full border border-line-strong font-semibold`}>Save as routine</button>
      <button type="button" onClick={onDone} className="min-h-14 w-full bg-accent px-4 font-semibold text-accent-ink">Done</button>
    </footer>
  </div>, document.body)
}
