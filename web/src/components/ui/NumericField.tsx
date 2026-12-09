import { useLayoutEffect, useRef, useState } from 'react'
import Field from './Field'
import { TOUCH_MIN_CLASS } from './touch'

interface NumericFieldProps {
  readonly label: string
  /** `null` is absent. It is never zero — see `parseValue`. */
  readonly value: number | null
  readonly onValueChange: (value: number | null) => void
  readonly hint?: string
  readonly error?: string
  readonly min?: number
  readonly max?: number
  readonly step?: number
  /**
   * Overrides the input's accessible name without changing its visible `label` text. For the one
   * caller that needs it (`RackEditor.tsx`'s handle-weight field, once a page renders more than one
   * entry): several identically-labelled fields read the same to a sighted user by design, but
   * `aria-label` gives each a distinct name for assistive tech, which visible text alone cannot.
   */
  readonly ariaLabel?: string
  /** Shown inside the box, right-aligned (kg, reps). Decorative: the label already names the field. */
  readonly unit?: string
}

/**
 * An empty input is ABSENT, never zero.
 *
 * Spec §4: this rule moves into the primitive rather than being restated at each call site.
 * `rir: 0` is a set taken to failure, so a cleared box that reported `0` would record the hardest
 * possible set — a silent data corruption that looks like a successful edit. Exported so `SetRow`
 * (phase 3, still hand-rolling its own fields) can share this implementation rather than carry a
 * second copy of the single most damaging confusion in the app.
 */
export function parseValue(raw: string): number | null {
  if (raw.trim() === '') return null
  const parsed = Number(raw.replace(',', '.'))
  return Number.isFinite(parsed) ? parsed : null
}

export default function NumericField({
  label,
  value,
  onValueChange,
  hint,
  error,
  min,
  max,
  step,
  ariaLabel,
  unit,
}: NumericFieldProps) {
  const edited = useRef(false)
  const [input, setInput] = useState({ value, unit, text: value == null ? '' : String(value) })
  if (input.value !== value || input.unit !== unit) {
    setInput({ value, unit, text: edited.current && input.unit === unit ? input.text : value == null ? '' : String(value) })
  }
  useLayoutEffect(() => { edited.current = false })
  return (
    <Field label={label} hint={hint} error={error}>
      {({ id, describedBy }) => (
        <div className="relative flex">
          <input
            id={id}
            aria-label={ariaLabel}
            aria-describedby={describedBy}
            aria-invalid={error !== undefined || undefined}
            type="number"
            // `decimal` rather than `numeric`: loads are 82.5 as often as they are 80.
            inputMode="decimal"
            min={min}
            max={max}
            step={step}
            value={input.text}
            onBlur={() => setInput({ value, unit, text: value == null ? '' : String(value) })}
            // `onInput`, not `onChange`: a lone `-` (or any transiently invalid entry) leaves a
            // `type="number"` box's `.value` at `''`, and React's `onChange` de-dupes on the value
            // string so it never fires for that keystroke — the box would keep reporting the last
            // parseable number while showing nothing. `onInput` fires on every keystroke.
            onInput={(event) => {
              const text = event.currentTarget.value
              edited.current = true
              setInput({ value, unit, text })
              onValueChange(parseValue(text))
            }}
            className={`${TOUCH_MIN_CLASS} w-full rounded-control border border-line-strong bg-surface px-3 font-condensed text-xl tabular-nums text-ink ${unit === undefined ? '' : 'pr-10'}`}
          />
          {unit !== undefined && (
            <span aria-hidden="true" className="pointer-events-none absolute inset-y-0 right-3 flex items-center font-condensed text-xs font-semibold text-ink-mute">
              {unit}
            </span>
          )}
        </div>
      )}
    </Field>
  )
}
