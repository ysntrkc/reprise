import { useEffect, useId, useRef, useState } from 'react'
import Button from '../../components/ui/Button'
import Icon from '../../components/ui/Icon'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import {
  COLUMN_TARGETS,
  IGNORE,
  UNCHOSEN,
  duplicateIndexes,
  initialChoices,
  statusLine,
  toColumnMap,
} from './columnMap'
import type { ColumnMap, ImportColumn } from './importClient'

type Props = {
  fileName: string
  columns: ImportColumn[]
  busy: boolean
  onPreview: (map: ColumnMap) => void
  onCancel: () => void
}

/**
 * The step between choosing a generic CSV and its preview: what each header of the file means.
 * Choices start from what the server mapped by name, and Preview stays off until the file has a
 * date, an exercise and a measure, each column used once. The same rules are checked again on
 * submit, so a submit that skips the disabled button still sends nothing.
 */
export default function ColumnMapStep({ fileName, columns, busy, onPreview, onCancel }: Props) {
  const [choices, setChoices] = useState(() => initialChoices(columns))
  const baseId = useId()
  const heading = useRef<HTMLHeadingElement>(null)
  // The step replaces whatever had focus (a file input's dialog, or the Edit column map button
  // that unmounts), so a screen reader starts at its title rather than at the top of the page.
  useEffect(() => { heading.current?.focus() }, [])
  const status = statusLine(columns, choices)
  const duplicates = duplicateIndexes(choices)

  const choose = (index: number, value: string) =>
    setChoices((current) => current.map((choice, at) => (at === index ? value : choice)))

  return (
    <form
      aria-labelledby={`${baseId}-title`}
      onSubmit={(event) => {
        event.preventDefault()
        if (status.ready && !busy) onPreview(toColumnMap(columns, choices))
      }}
      className="mt-3 flex flex-col gap-3"
    >
      <div>
        <h3 ref={heading} tabIndex={-1} id={`${baseId}-title`} className="font-condensed text-xl font-semibold text-ink">Map CSV columns</h3>
        <p className="mt-1 text-sm text-ink-dim">
          Choose a date, an exercise name and at least one measure: weight, reps, duration or distance.
        </p>
      </div>

      <div className="flex items-center gap-3 border border-line bg-surface p-3">
        <Icon name="exercises" className="size-6 shrink-0 text-ink-dim" />
        <div className="min-w-0 text-sm">
          <strong className="block truncate text-ink">{fileName}</strong>
          <span className="text-ink-dim">Generic CSV · {columns.length} columns</span>
        </div>
      </div>

      <div role="group" aria-label="CSV column mapping" className="flex flex-col">
        <div aria-hidden="true" className="grid grid-cols-2 gap-3 pb-1 text-xs text-ink-dim">
          <span>File column and samples</span>
          <span>Reprise column</span>
        </div>
        {columns.map((column, index) => {
          const id = `${baseId}-${index}`
          return (
            <div key={`${column.header}-${index}`} className="grid grid-cols-2 items-start gap-3 border-t border-line py-3">
              <div className="min-w-0">
                <label htmlFor={id} className="block break-words text-base font-semibold text-ink">{column.header}</label>
                <div id={`${id}-samples`} className="mt-1 flex flex-col text-xs text-ink-dim">
                  {column.samples.map((sample, at) => (
                    <span key={at} className="break-words">{sample}</span>
                  ))}
                </div>
              </div>
              <div className="relative">
                <select
                  id={id}
                  value={choices[index]}
                  aria-describedby={`${id}-samples`}
                  aria-invalid={duplicates.includes(index) ? true : undefined}
                  disabled={busy}
                  onChange={(event) => choose(index, event.target.value)}
                  className={`${TOUCH_MIN_CLASS} w-full appearance-none rounded-control border border-line-strong bg-surface py-2 pl-3 pr-10 text-sm text-ink aria-invalid:border-2 aria-invalid:border-warn disabled:opacity-60`}
                >
                  <option value={UNCHOSEN}>Choose column</option>
                  {COLUMN_TARGETS.map((target) => (
                    <option key={target.value} value={target.value}>{target.label}</option>
                  ))}
                  <option value={IGNORE}>Ignore</option>
                </select>
                <Icon name="chevron" className="pointer-events-none absolute right-3 top-1/2 size-5 -translate-y-1/2 text-ink-dim" />
              </div>
            </div>
          )
        })}
      </div>

      <div role="status" aria-live="polite" className={`flex items-center gap-2 text-sm ${status.ready ? 'text-ink-dim' : 'text-warn'}`}>
        <Icon name={status.ready ? 'check' : 'warn'} className="size-5 shrink-0" />
        <span>{status.text}</span>
      </div>
      <Button type="submit" size="lg" disabled={busy || !status.ready} className="w-full">
        {busy ? 'Previewing…' : 'Preview'}
      </Button>
      <Button variant="secondary" disabled={busy} onClick={onCancel} className="w-full">
        Choose another file
      </Button>
    </form>
  )
}
