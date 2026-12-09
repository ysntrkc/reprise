import { useEffect, useId, useRef, useState } from 'react'
import Button from '../ui/Button'
import Field from '../ui/Field'
import NumericField, { parseValue } from '../ui/NumericField'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import PlateChip from '../ui/PlateChip'
import Icon from '../ui/Icon'
import { validateEntry } from '../../features/equipment/draft'
import { implementCountFor, kindName } from '../../features/equipment/kinds'
import { subsFor, valueOfSub } from '../../features/equipment/ladder'
import { isNative, unitOf, type RackEntry, type RackMode, type WeightUnit } from '../../features/equipment/model'

type RackEditorProps = {
  entry: RackEntry
  onChange: (entry: RackEntry) => void
}

/** An entry's editable fields, in its OWN unit and whichever wire form it is stored in. */
type Fields = {
  base: number
  step: number | null
  min: number | null
  max: number | null
  plates: { size: number; count: number }[]
}

const fieldsOf = (entry: RackEntry): Fields =>
  isNative(entry)
    ? { base: entry.base, step: entry.step, min: entry.min, max: entry.max, plates: entry.plates }
    : {
        base: entry.baseKg, step: entry.stepKg, min: entry.minKg, max: entry.maxKg,
        plates: entry.plates.map((plate) => ({ size: plate.sizeKg, count: plate.count })),
      }

/** The entry with `next` written back under its own wire names: a legacy entry never gains native fields. */
function withFields(entry: RackEntry, next: Fields): RackEntry {
  if (isNative(entry)) return { ...entry, ...next }
  return {
    ...entry, baseKg: next.base, stepKg: next.step, minKg: next.min, maxKg: next.max,
    plates: next.plates.map((plate) => ({ sizeKg: plate.size, count: plate.count })),
  }
}

/**
 * The generous, arbitrary ceiling `ladderFor` needs only for the unbounded PLENTIFUL branch — COUNT
 * and RANGE are finite by construction and ignore it entirely (`ladder.ts`). 200 kg previews well
 * past any handle weight and step size a home rack or commercial gym plausibly describes; it bounds
 * nothing the user types or saves, only how far this screen's own live preview walks.
 */
const PREVIEW_CEILING_KG = 200

/**
 * Fix round 1, item 1: "COUNT and RANGE are finite by construction" was never a claim that they are
 * *small* — three plate sizes at 50 per end reaches 401 distinct weights, and a PLENTIFUL entry with
 * a populated `stepKg` walks `PREVIEW_CEILING_KG` in steps just as unboundedly. The card keeps its
 * `N weights` headline as the FULL count (ruling R24 depends on that landmark and its exact text)
 * and renders only the first `PREVIEW_CHIP_LIMIT` chips, with an explicit "+ N more" for the rest.
 *
 * The cap lives HERE, at render, never inside `ladderFor`. This branch already has the scar from
 * the other choice: an earlier round bounded `subsetSums` by a ceiling and silently truncated a
 * legitimate COUNT ladder below its true maximum (the regression test guarding that is in
 * `ladder.test.ts` — not touched by this fix). `ladderFor` keeps returning the whole truth; only
 * this card abbreviates what it shows.
 */
const PREVIEW_CHIP_LIMIT = 12

/**
 * Finding 5 (final review round): `model.ts`'s `plateSchema.count` caps at 100 (`.max(100)`), and
 * the server enforces the same `@Max(100)` — but nothing at this stepper stopped a tap past it.
 * Writing `count: 101` into the mirror is not a validation error the user ever sees: the next
 * `parseRack` read hits `model.ts`'s "one malformed entry drops itself" rule and the whole entry —
 * the rack the user just described — silently vanishes, and the push to the server dead-letters as
 * MALFORMED. Clamping here, at the control that produces the value, keeps it from ever being typed
 * into existence.
 */
const MAX_PLATE_COUNT = 100

const MODES: ReadonlyArray<{ value: RackMode; label: string }> = [
  { value: 'COUNT', label: 'Count' },
  { value: 'RANGE', label: 'Range' },
  { value: 'PLENTIFUL', label: 'Full rack' },
]

/**
 * The clamp is unreachable through the UI and deliberately kept anyway: the `+` button carries
 * `disabled={plate.count === MAX_PLATE_COUNT}`, so that button is the path a test can exercise and
 * the one that actually enforces the cap. This bound exists for a caller that is not that button —
 * a malformed `onChange`, or a future control — and no test pins it, because writing one would mean
 * calling this function in a way the component never does.
 */
function updatePlateCount(plates: Fields['plates'], size: number, deltaCount: number): Fields['plates'] {
  return plates.map((plate) =>
    plate.size === size
      ? { ...plate, count: Math.min(MAX_PLATE_COUNT, Math.max(0, plate.count + deltaCount)) }
      : plate,
  )
}

type PlateRowProps = {
  plate: Fields['plates'][number]
  unit: WeightUnit
  kind: string
  implementCount: number
  onIncrement: () => void
  onDecrement: () => void
  onRemove: () => void
}

function PlateRow({ plate, unit, kind, implementCount, onIncrement, onDecrement, onRemove }: PlateRowProps) {
  const perEnd = Math.floor(plate.count / (implementCount * 2))
  const size = `${plate.size} ${unit}`
  return (
    <li className="border-b border-line first:border-t">
      <div className="grid min-h-14 grid-cols-[56px_minmax(0,1fr)_auto] items-center gap-3">
        <PlateChip mass={plate.size} unit={unit} chrome={kind !== 'BARBELL'} />
        <span className="text-xs text-ink-dim">
          {perEnd} {kind === 'BARBELL' ? 'per side' : 'per end, each handle'}
        </span>
        <span className="flex items-center">
          <button
            type="button"
            aria-label={`Remove one ${size} plate`}
            onClick={onDecrement}
            disabled={plate.count === 0}
            className={`${TOUCH_MIN_CLASS} size-11 rounded-control border border-line-strong text-lg text-ink disabled:border-line disabled:text-ink-mute`}
          >
            −
          </button>
          <output className="w-10 text-center font-condensed text-xl font-bold tabular-nums text-ink">{plate.count}</output>
          <button
            type="button"
            aria-label={`Add one ${size} plate`}
            onClick={onIncrement}
            disabled={plate.count === MAX_PLATE_COUNT}
            className={`${TOUCH_MIN_CLASS} size-11 rounded-control border border-line-strong text-lg text-ink disabled:border-line disabled:text-ink-mute`}
          >
            +
          </button>
        </span>
      </div>
      <Button variant="ghost" onClick={onRemove} aria-label={`Remove ${size} plate size`} className="text-xs">
        Remove size
      </Button>
    </li>
  )
}

/**
 * Screen 09. One equipment entry — the design spec (§3) scopes an entry to one place *and one
 * equipment kind*, so a place with several kinds of equipment renders several of these, one per
 * entry; the list itself is `RackEditorPage`'s concern, not this component's.
 *
 * **Not a plain controlled component.** It holds its own draft (`local`), reported outward through
 * `onChange` on every edit — the same shape `WeightEntry.tsx`'s own `text` state already uses, and
 * for the same reason: a fully controlled input that waits for the parent to hand a new `entry`
 * back down cannot promise the render-time recompute this screen exists for if the parent ever
 * batches or defers that round trip. `local` re-syncs from `entry` only when the incoming prop is
 * not the object this component itself last emitted — i.e. a genuine external change (the page
 * loading a different entry, a background pull) — never on the component's own edit landing back
 * as a prop.
 *
 * The "Can reach" card calls `subsFor` directly in the render body — no debounce, no
 * effect — which is the whole point of `ladder.ts` being pure. Recomputing on every keystroke is
 * "the feedback that proves the app understood the input" (design spec §3).
 */
export default function RackEditor({ entry, onChange }: RackEditorProps) {
  // The hardware decides the unit, never the account: a pound rack stays pounds under a kg account.
  const unit = unitOf(entry)
  const [local, setLocal] = useState(entry)
  const lastEmitted = useRef(entry)
  const [newPlateSize, setNewPlateSize] = useState('')
  const [plateError, setPlateError] = useState<string | undefined>()
  const plateErrorId = useId()

  useEffect(() => {
    if (entry !== lastEmitted.current) {
      lastEmitted.current = entry
      setLocal(entry)
    }
  }, [entry])

  const update = (next: RackEntry) => {
    lastEmitted.current = next
    setLocal(next)
    onChange(next)
  }

  const fields = fieldsOf(local)
  const errors = validateEntry(local)
  const edit = (patch: Partial<Fields>) => update(withFields(local, { ...fields, ...patch }))
  const setMode = (mode: RackMode) => update({ ...local, mode })

  const incrementPlate = (size: number) => edit({ plates: updatePlateCount(fields.plates, size, 1) })
  const decrementPlate = (size: number) => edit({ plates: updatePlateCount(fields.plates, size, -1) })
  const removePlateSize = (size: number) => {
    setPlateError(undefined)
    edit({ plates: fields.plates.filter((plate) => plate.size !== size) })
  }

  const addPlateSize = () => {
    // `parseValue` already encodes "empty is absent, never zero"; an ad hoc `Number(...)` here was
    // a second, untested copy of that rule.
    const size = parseValue(newPlateSize)
    if (size == null || size <= 0) return
    if (fields.plates.some((plate) => plate.size === size)) return
    const next = withFields(local, { ...fields, plates: [...fields.plates, { size, count: 0 }] })
    // A size the model would refuse (off the grid, a 13th, too large) is told to the user here,
    // never added and never rounded into validity.
    const refused = validateEntry(next).plates
    if (refused !== undefined) {
      setPlateError(refused)
      return
    }
    setPlateError(undefined)
    update(next)
    setNewPlateSize('')
  }

  const implementCount = implementCountFor(local.kind) ?? local.implementCount
  // An entry with errors describes nothing the model would read, so it previews nothing.
  const sized = { ...local, implementCount }
  const ladder = Object.keys(errors).length > 0 ? [] : subsFor(sized, PREVIEW_CEILING_KG).subs.map((sub) => valueOfSub(sub, unit))
  const shownPlateError = plateError ?? errors.plates
  const baseLabel = local.kind === 'BARBELL' ? 'Bar weight' : 'Handle weight'

  return (
    <div className="grid gap-4">
      <div role="group" aria-label="Mode" className="grid grid-cols-3 rounded-control border border-line-strong">
        {MODES.map(({ value, label }) => (
          <button
            key={value}
            type="button"
            aria-pressed={local.mode === value}
            onClick={() => setMode(value)}
            className={`${TOUCH_MIN_CLASS} border-l border-line border-b-2 text-sm font-semibold first:border-l-0 ${
              local.mode === value ? 'border-b-accent bg-accent-tint text-ink' : 'border-b-transparent text-ink-dim'
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {local.mode !== 'RANGE' && (
        <NumericField
          label={baseLabel}
          // Keep each entry's accessible name distinct when several editors share a page.
          ariaLabel={`${baseLabel} (${kindName(local.kind)}) (${unit})`}
          // A new pound loadable handle has no preset: the field starts empty, not at a guessed 0.
          value={isNative(local) && local.kind === 'LOADABLE_DUMBBELL' && fields.base === 0 ? null : fields.base}
          onValueChange={(value) => edit({ base: value ?? 0 })}
          unit={unit}
          error={errors.base}
        />
      )}

      {local.mode === 'COUNT' && (
        <div className="grid gap-4">
          <div>
            <p className="mb-2 text-xs font-semibold uppercase tracking-wider text-ink-dim">
              Plates · total{implementCount === 2 ? ', both handles' : ''}
            </p>
            <ul>
              {fields.plates.map((plate) => (
                <PlateRow
                  key={plate.size}
                  plate={plate}
                  unit={unit}
                  kind={local.kind}
                  implementCount={implementCount}
                  onIncrement={() => incrementPlate(plate.size)}
                  onDecrement={() => decrementPlate(plate.size)}
                  onRemove={() => removePlateSize(plate.size)}
                />
              ))}
            </ul>
            <div className="mt-3 flex flex-wrap items-end gap-2">
              <Field label={`New plate size (${unit})`}>
                {({ id }) => (
                  <input
                    id={id}
                    inputMode="decimal"
                    value={newPlateSize}
                    aria-invalid={shownPlateError !== undefined || undefined}
                    aria-describedby={shownPlateError !== undefined ? plateErrorId : undefined}
                    onChange={(event) => { setNewPlateSize(event.target.value); setPlateError(undefined) }}
                    className={`${TOUCH_MIN_CLASS} w-24 rounded-control border border-line-strong bg-surface p-2 font-condensed text-xl tabular-nums text-ink`}
                  />
                )}
              </Field>
              <Button variant="ghost" onClick={addPlateSize} className="flex-1 border border-dashed border-ink-mute">
                + Add a plate size
              </Button>
            </div>
            {shownPlateError !== undefined && (
              <p id={plateErrorId} role="alert" className="mt-2 text-xs font-semibold text-warn">{shownPlateError}</p>
            )}
          </div>
        </div>
      )}

      {local.mode === 'RANGE' && (
        <div className="grid grid-cols-3 gap-3">
          <NumericField label="Lightest" ariaLabel={`Lightest (${unit})`} value={fields.min} onValueChange={(min) => edit({ min })} unit={unit} error={errors.min} />
          <NumericField label="Heaviest" ariaLabel={`Heaviest (${unit})`} value={fields.max} onValueChange={(max) => edit({ max })} unit={unit} error={errors.max} />
          <NumericField label="Step" ariaLabel={`Step (${unit})`} value={fields.step} onValueChange={(step) => edit({ step })} unit={unit} error={errors.step} />
        </div>
      )}

      {local.mode === 'PLENTIFUL' && (
        <div className="grid gap-2">
          <NumericField label="Smallest jump" ariaLabel={`Smallest jump (${unit})`} value={fields.step} onValueChange={(step) => edit({ step })} unit={unit} error={errors.step} />
          <p className="text-xs text-ink-dim">
            Reprise just assumes a full rack: every weight above the {local.kind === 'BARBELL' ? 'bar' : 'handle'}, stepped by the smallest jump.
          </p>
        </div>
      )}

      <section aria-label="Can reach" aria-live="polite" className="grid gap-2 border border-line bg-ground p-3">
        <div className="flex items-baseline justify-between gap-2">
          <span className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-ink-dim">
            <Icon name="plates" className="size-4" /> Can reach
          </span>
          <p className="font-condensed text-2xl font-bold tabular-nums text-ink">
            {ladder.length} weight{ladder.length === 1 ? '' : 's'}
          </p>
        </div>
        <ul className="flex flex-wrap gap-2">
          {ladder.slice(0, PREVIEW_CHIP_LIMIT).map((weight) => (
            <li key={weight} className="rounded-control border border-line px-2 py-1 font-condensed text-base font-semibold tabular-nums text-ink">
              {weight}
            </li>
          ))}
        </ul>
        {ladder.length > PREVIEW_CHIP_LIMIT && (
          <p className="text-xs text-ink-dim">{`+ ${ladder.length - PREVIEW_CHIP_LIMIT} more, up to ${ladder[ladder.length - 1]!} ${unit}`}</p>
        )}
      </section>
    </div>
  )
}
