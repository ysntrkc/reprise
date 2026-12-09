import { useState } from 'react'
import {
  CUSTOM_RANGE_MESSAGES,
  RANGE_PRESETS,
  validateCustomRange,
  type StatsRange,
} from '../../features/stats/range'
import Button from '../ui/Button'
import Field from '../ui/Field'
import { TOUCH_MIN_CLASS } from '../ui/touch'

// There is no shared input class in this app yet — `LoginPage` still carries its own
// `rounded border p-2`. This is the chrome-token spelling of the same thing, at the touch floor.
const INPUT_CLASS = `${TOUCH_MIN_CLASS} rounded-control border border-line bg-surface px-3 text-ink`

/** The applied range as one comparable value, so an incoming change can be recognised. */
const identity = (range: StatsRange): string =>
  range.kind === 'custom' ? `custom:${range.from}:${range.to}` : range.preset

interface RangeControlProps {
  readonly range: StatsRange
  readonly onChange: (range: StatsRange) => void
}

export default function RangeControl({ range, onChange }: RangeControlProps) {
  const [applied, setApplied] = useState(() => identity(range))
  const [custom, setCustom] = useState(range.kind === 'custom')
  const [from, setFrom] = useState(range.kind === 'custom' ? range.from : '')
  const [to, setTo] = useState(range.kind === 'custom' ? range.to : '')

  // Adjusting state during render when a prop changes, as React documents it. `range` is rebuilt
  // from the URL on every render, so the comparison is on its value, never its identity — and the
  // panel follows a back navigation instead of outliving the URL that opened it.
  //
  // `from`/`to` are deliberately NOT cleared when the incoming range is a preset: a pair typed and
  // then abandoned by a mis-tapped preset is kept, so reopening Custom does not mean retyping it.
  // Nothing is applied without an explicit Apply against inputs the user can see.
  if (identity(range) !== applied) {
    setApplied(identity(range))
    setCustom(range.kind === 'custom')
    if (range.kind === 'custom') {
      setFrom(range.from)
      setTo(range.to)
    }
  }

  const error = validateCustomRange(from, to)

  const choose = (next: StatsRange) => {
    setCustom(false)
    onChange(next)
  }

  return (
    <div className="mb-4 flex flex-col gap-2">
      <div role="group" aria-label="Range" className="flex flex-wrap gap-2">
        {RANGE_PRESETS.map((option) => (
          <Button
            key={option.preset}
            variant="secondary"
            className={!custom && range.kind === 'preset' && range.preset === option.preset ? 'border-accent bg-accent-tint text-ink' : 'border-line text-ink-dim'}
            aria-pressed={!custom && range.kind === 'preset' && range.preset === option.preset}
            onClick={() => choose({ kind: 'preset', preset: option.preset })}
          >
            {option.label}
          </Button>
        ))}
        <Button variant="secondary" className={custom ? 'border-accent bg-accent-tint text-ink' : 'border-line text-ink-dim'} aria-pressed={custom} onClick={() => setCustom(true)}>
          Custom
        </Button>
      </div>

      {custom && (
        <div className="flex flex-col gap-2">
          <div className="grid grid-cols-2 gap-2">
            <Field label="From">
              {({ id }) => (
                <input
                  id={id}
                  type="date"
                  value={from}
                  onChange={(event) => setFrom(event.target.value)}
                  className={INPUT_CLASS}
                />
              )}
            </Field>
            <Field label="To">
              {({ id }) => (
                <input
                  id={id}
                  type="date"
                  value={to}
                  onChange={(event) => setTo(event.target.value)}
                  className={INPUT_CLASS}
                />
              )}
            </Field>
          </div>
          {error !== null && (
            <p role="alert" className="text-xs text-warn">
              {CUSTOM_RANGE_MESSAGES[error]}
            </p>
          )}
          <Button variant="secondary"
            disabled={error !== null}
            onClick={() => {
              if (error === null) onChange({ kind: 'custom', from, to })
            }}
          >
            Apply
          </Button>
        </div>
      )}
    </div>
  )
}
