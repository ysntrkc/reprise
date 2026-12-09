import { useState, type KeyboardEvent } from 'react'
import Button from '../ui/Button'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { fromDisplay, toDisplay, type WeightUnit } from '../../features/units/units'
import { commitCell, entryFromRows, missingRepsSet, rowsOf } from '../../features/routine/setRows'
import type { RoutineExerciseDraft } from '../../features/routine/writes'

const MAX_KG = 9999.99
const MAX_ROWS = 100

/** Typed in the account unit, held in kg at 0.01 (R12). Out-of-range or unparsable text holds no weight. */
function parseKg(raw: string, unit: WeightUnit): number | null {
  const normalized = raw.replace(',', '.').trim()
  const parsed = normalized === '' ? Number.NaN : Number(normalized)
  const kg = Number.isFinite(parsed) && parsed >= 0 ? fromDisplay(parsed, unit) : Number.NaN
  return kg <= MAX_KG ? Math.round(kg * 100) / 100 : null
}

/**
 * One input that hands its text over on blur or Enter, not per keystroke (spec A3): fill-down at
 * commit means typing "60" must not first fill every row with "6".
 */
function CommitInput({ value, onCommit, ...props }: {
  value: string; onCommit: (raw: string) => void; 'aria-label': string; 'aria-invalid'?: boolean
  inputMode?: 'decimal'; maxLength?: number; className: string
}) {
  const [text, setText] = useState(value)
  const [shown, setShown] = useState(value)
  if (shown !== value) {
    setShown(value)
    setText(value)
  }
  // Show what was stored: text that stores nothing new (out of range, not a number) goes back to the value.
  const commit = () => { if (text !== value) { onCommit(text); setText(value) } }
  // Enter would otherwise submit the routine form from inside a row.
  const onKeyDown = (event: KeyboardEvent) => { if (event.key === 'Enter') { event.preventDefault(); commit() } }
  return <input {...props} value={text} onChange={(event) => setText(event.target.value)} onBlur={commit} onKeyDown={onKeyDown} />
}

/** The per-set targets editor: a row per set for a lift. */
export default function SetRowsField({ exercise, onChange }: {
  exercise: RoutineExerciseDraft
  onChange: (next: RoutineExerciseDraft) => void
}) {
  const unit = useWeightUnit()
  const rows = rowsOf(exercise)
  const missing = missingRepsSet(exercise)
  const write = (reps: string[], weights: (number | null)[], countEdited = false) =>
    onChange(entryFromRows(exercise, { reps, weights }, countEdited))
  const cell = `${TOUCH_MIN_CLASS} w-full border border-line-strong bg-ground px-3 font-condensed text-xl tabular-nums text-ink`
  const head = 'font-condensed text-[11px] font-semibold uppercase tracking-widest text-ink-dim'
  return (
    <div className="flex flex-col gap-4">
      <div role="group" aria-label="Sets" className="grid grid-cols-[44px_minmax(0,1fr)_minmax(0,1.2fr)_44px] items-center gap-x-2 gap-y-1.5">
        <span className={`${head} text-center`}>Set</span><span className={head}>Reps</span><span className={head}>Starting weight</span><span />
        {rows.reps.map((value, index) => <div key={index} className="contents">
          <span className="text-center font-condensed font-semibold text-ink-dim">{index + 1}</span>
          <CommitInput aria-label={`Set ${index + 1} reps`} aria-invalid={missing === index + 1 || undefined} maxLength={20}
            className={`${cell} aria-invalid:border-warn`} value={value}
            onCommit={(raw) => write(commitCell(rows.reps, index, raw.trim(), (reps) => reps === ''), rows.weights)} />
          <div className="relative">
            <CommitInput aria-label={`Set ${index + 1} starting weight`} inputMode="decimal" className={`${cell} pr-10`}
              value={rows.weights[index] == null ? '' : String(toDisplay(rows.weights[index], unit))}
              onCommit={(raw) => write(rows.reps, commitCell(rows.weights, index, parseKg(raw, unit), (kg) => kg == null))} />
            <span aria-hidden="true" className="pointer-events-none absolute inset-y-0 right-3 flex items-center font-condensed text-xs font-semibold text-ink-mute">{unit}</span>
          </div>
          <Button variant="ghost" aria-label={`Remove set ${index + 1}`} disabled={rows.reps.length === 1}
            onClick={() => write(rows.reps.filter((_value, at) => at !== index), rows.weights.filter((_value, at) => at !== index), true)}>×</Button>
        </div>)}
      </div>
      {missing != null && <p role="alert" className="text-[13px] leading-[18px] text-warn">Give set {missing} its reps, or clear them all</p>}
      <Button variant="secondary" className="self-start px-3" disabled={rows.reps.length >= MAX_ROWS}
        onClick={() => write([...rows.reps, rows.reps[rows.reps.length - 1] ?? ''], [...rows.weights, rows.weights[rows.weights.length - 1] ?? null], true)}>Add set</Button>
      <p className="text-[13px] leading-[18px] text-ink-dim">Type into any set while the column is empty and every set takes that value. After that, each set changes on its own.</p>
      <p className="text-[13px] leading-[18px] text-ink-dim">Starting weights are used until you have history for this exercise. After that your last session and progression decide the weight.</p>
    </div>
  )
}
