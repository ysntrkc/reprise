import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight, toDisplay, fromDisplay } from '../../features/units/units'
import { useEffect, useRef, useState } from 'react'
import { parseValue } from '../ui/NumericField'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import Button from '../ui/Button'
import type { Observed } from '../../features/equipment/inference'
import type { RackEntry } from '../../features/equipment/model'
import { chipsFor, type Chip } from '../../features/equipment/chips'
import { missingToday, missingTodayFor, restoreToday } from '../../features/equipment/corrections'

type WeightEntryProps = {
  label: string
  value: number | null
  sessionId: string
  observed: Observed | null
  rack: RackEntry | null
  /** 2 when the value is a dumbbell total: chips stay the rack's per-hand rungs and write a pair. */
  hands?: 1 | 2
  readOnly: boolean
  onChange: (value: number | null) => void
}

function chipClass(state: Chip['state']): string {
  switch (state) {
    case 'CURRENT': return 'border border-accent bg-accent-tint text-ink'
    case 'USED': return 'border border-line bg-surface text-ink'
    case 'NEXT': return 'border border-dashed border-ink-mute text-ink'
    case 'REACHABLE': return 'border border-line-strong text-ink-dim'
  }
}

/** Readout and shortcuts change the sheet's draft, never the logged set. */
export default function WeightEntry({ label, value, sessionId, observed, rack, hands = 1, readOnly, onChange }: WeightEntryProps) {
  const unit = useWeightUnit()
  const parseKg = (raw: string) => { const parsed = parseValue(raw); return parsed == null ? null : fromDisplay(parsed, unit) }
  const [hidden, setHidden] = useState(() => missingTodayFor(window.localStorage, sessionId))
  // Hidden chips stay rungs; only the offer and the written value are totals.
  const chips = chipsFor({ observed, rack, currentKg: value == null ? null : value / hands, excludedToday: hidden, hands })
  // Keep draft text so a trailing decimal point survives until the next keystroke.
  const [text, setText] = useState(value == null ? '' : String(toDisplay(value, unit)))
  const input = useRef<HTMLInputElement>(null)
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const origin = useRef({ x: 0, y: 0 })
  const longPressed = useRef<number | null>(null)

  useEffect(() => {
    if (parseKg(text) !== value) setText(value == null ? '' : String(toDisplay(value, unit)))
  }, [value, unit])
  useEffect(() => () => { if (timer.current != null) clearTimeout(timer.current) }, [])

  const cancelPress = () => {
    if (timer.current != null) clearTimeout(timer.current)
    timer.current = null
  }
  const hide = (kg: number) => {
    missingToday(window.localStorage, sessionId, kg)
    setHidden(missingTodayFor(window.localStorage, sessionId))
    input.current?.focus()
  }

  return (
    <div className="flex flex-col gap-4">
      <label className="flex items-baseline gap-2 border-b-2 border-accent pb-0.5">
        <input
          ref={input}
          type="text"
          inputMode="decimal"
          aria-label={label}
          disabled={readOnly}
          value={text}
          onInput={(event) => {
            const raw = event.currentTarget.value
            setText(raw)
            onChange(parseKg(raw))
          }}
          className="min-h-touch min-w-0 flex-1 bg-transparent font-condensed text-[76px] leading-[80px] font-bold tabular-nums text-ink outline-none caret-accent-text"
        />
        <span aria-hidden="true" className="font-condensed text-2xl font-semibold text-ink-dim">{unit}</span>
      </label>
      <p className="text-xs text-ink-dim">Type anything. A weight is never blocked for not being on file.</p>
      {chips.length > 0 && (
        <div className="flex flex-col gap-2">
          <div className="text-xs font-semibold uppercase tracking-wide text-ink-dim">What you&apos;ve used here</div>
          <div className="flex flex-wrap gap-2">
            {chips.map((chip) => (
              <button
                key={chip.weightKg}
                type="button"
                disabled={readOnly}
                onPointerDown={(event) => {
                  cancelPress()
                  longPressed.current = null
                  origin.current = { x: event.clientX, y: event.clientY }
                  timer.current = setTimeout(() => {
                    longPressed.current = chip.weightKg
                    hide(chip.weightKg)
                  }, 500)
                }}
                onPointerUp={cancelPress}
                onPointerLeave={cancelPress}
                onPointerCancel={cancelPress}
                onPointerMove={(event) => {
                  if (Math.hypot(event.clientX - origin.current.x, event.clientY - origin.current.y) > 10) cancelPress()
                }}
                onContextMenu={(event) => event.preventDefault()}
                onKeyDown={(event) => {
                  if (event.key === 'Delete' || event.key === 'Backspace') {
                    event.preventDefault()
                    cancelPress()
                    hide(chip.weightKg)
                  }
                }}
                onClick={() => {
                  if (longPressed.current === chip.weightKg) { longPressed.current = null; return }
                  longPressed.current = null
                  setText(String(toDisplay(chip.weightKg * hands, unit)))
                  onChange(chip.weightKg * hands)
                }}
                className={`${TOUCH_MIN_CLASS} min-w-14 touch-pan-y select-none rounded-control px-3 font-condensed text-xl font-semibold tabular-nums disabled:opacity-50 ${chipClass(chip.state)}`}
                aria-label={formatWeight(chip.weightKg * hands, unit)}
              >{toDisplay(chip.weightKg * hands, unit)}</button>
            ))}
          </div>
          <div className="flex flex-wrap gap-x-3.5 gap-y-1 text-xs text-ink-dim">
            {(['USED', 'NEXT', 'REACHABLE'] as const).map((state, index) => (
              <span key={state}>
                <i aria-hidden="true" className={`mr-1 inline-block h-2.5 w-3.5 ${chipClass(state)}`} />
                {['Lifted here', 'Next jump', 'Rack can load'][index]}
              </span>
            ))}
          </div>
          <p className="text-xs text-ink-dim">Not here today? Hold a weight, or press Delete or Backspace on a focused chip.</p>
        </div>
      )}
      {hidden.length > 0 && (
        <div className="flex flex-wrap items-center gap-2 text-sm text-ink-dim">
          <span>Hidden today: {hidden.map((kg) => formatWeight(kg, unit)).join(', ')}</span>
          <Button variant="ghost" disabled={readOnly} onClick={() => {
            hidden.forEach((kg) => restoreToday(window.localStorage, sessionId, kg))
            setHidden(missingTodayFor(window.localStorage, sessionId))
          }}>Show again</Button>
        </div>
      )}
    </div>
  )
}
