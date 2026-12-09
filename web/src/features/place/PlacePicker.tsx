import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { usePlaces } from './usePlaces'

type PlacePickerProps = {
  label: string
  value: string | null
  onChange: (value: string | null) => void
  /** Whether "no place" is itself an offerable choice. All three of Task 12's call sites pass
   *  true — the field is optional on the History filter, a session and a routine alike — kept
   *  configurable rather than hardcoded so a future mandatory-place caller does not have to fork
   *  this component to drop the option. */
  allowEmpty: boolean
  /** Required when `allowEmpty` is true; the empty `<option>`'s own text. The three call sites say
   *  different things with it: the History filter's is a scope ("Any place" — not filtering), a
   *  session's or routine's own field states an absence ("No place"). */
  emptyOptionLabel?: string
  disabled?: boolean
  quiet?: boolean
}

/**
 * The `<select>` behind all three of Task 12's raw-id text inputs: `SessionFilters`' History
 * filter, `SessionHeader`'s own place, and `RoutineEditorPage`'s. Reading a `usePlaces()` result
 * naively into an option list gets two cases silently wrong — RULING 3 of the Task 12 brief names
 * both, and neither is visible from reading a call site built on this component alone:
 *
 * 1. **Resolving a name is not the same as offering a choice.** Name resolution reads
 *    `usePlaces(true)` — every place, active or archived — so a session logged at an
 *    since-archived place still renders that place's name instead of a blank or the raw id.
 * 2. **A selected archived place must not be silently dropped.** The *options* offered are
 *    filtered to active places, except the value this picker currently holds: if that value
 *    references an archived place, it is kept in the option list (marked `(archived)`) rather
 *    than omitted. A `<select>` given a `value` that matches none of its `<option>`s renders with
 *    nothing selected, and a caller that reads the DOM value back cannot tell that apart from the
 *    user having cleared the field themselves — which is exactly the silent-change-on-open bug
 *    RULING 3 describes for the routine editor.
 */
export default function PlacePicker({
  label,
  value,
  onChange,
  allowEmpty,
  emptyOptionLabel,
  disabled,
  quiet = false,
}: PlacePickerProps) {
  const places = usePlaces(true)
  const all = places ?? []
  const active = all.filter((place) => !place.archived)
  const selected = value === null ? undefined : all.find((place) => place.id === value)
  // `selected` is included only when it is archived: an active selection is already in `active`,
  // and adding it again would duplicate the <option>.
  const options = selected !== undefined && selected.archived ? [...active, selected] : active

  return (
    <Field label={label} quiet={quiet}>
      {({ id }) => (
        <select
          id={id}
          value={value ?? ''}
          disabled={disabled}
          onChange={(event) => onChange(event.target.value === '' ? null : event.target.value)}
          className={`${TOUCH_MIN_CLASS} w-full ${quiet ? 'border-0 bg-transparent text-sm text-ink-dim' : 'rounded-control border border-line bg-surface p-2 text-ink'}`}
        >
          {allowEmpty && <option value="">{emptyOptionLabel ?? ''}</option>}
          {options.map((place) => (
            <option key={place.id} value={place.id}>
              {place.archived ? `${place.name} (archived)` : place.name}
            </option>
          ))}
        </select>
      )}
    </Field>
  )
}
