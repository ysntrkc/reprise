import type { Ref, PointerEventHandler } from 'react'
import { ruleFor } from '../../features/progression/rules'
import Button from '../ui/Button'
import Field from '../ui/Field'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import type { RoutineExerciseDraft } from '../../features/routine/writes'
import type { FieldArrayWithId, UseFormRegister } from 'react-hook-form'
import type { RoutineDraft } from '../../features/routine/writes'
import type { LoggingKind } from '../../features/session/types'
import SetRowsField from './SetRowsField'
import { entryFigure } from '../../features/routine/perSet'

type ExerciseListItemProps = {
  field: FieldArrayWithId<RoutineDraft, 'exercises', 'fieldKey'>
  index: number
  count: number
  /**
   * The resolved catalogue name, or null when there is none to resolve. Required rather than
   * optional, following `ExerciseCard`'s precedent: an optional prop lets a call site silently
   * forget the lookup and render a placeholder for the common case, with nothing to catch it.
   */
  name: string | null
  register: UseFormRegister<RoutineDraft>
  kind: LoggingKind
  exercise: RoutineExerciseDraft
  open: boolean
  onOpen: () => void
  rowRef: Ref<HTMLLIElement>
  dragging: boolean
  insertion: boolean
  dragHandle: {
    onPointerDown: PointerEventHandler<HTMLElement>
    onPointerMove: PointerEventHandler<HTMLElement>
    onPointerUp: PointerEventHandler<HTMLElement>
    onPointerCancel: () => void
    onLostPointerCapture: () => void
  }
  onKindChange: (index: number, kind: LoggingKind) => void
  onMove: (from: number, to: number) => void
  onRemove: (index: number) => void
  /**
   * `RoutineExerciseKind`'s values, as {value, label} pairs. Passed down rather than imported here
   * so the set stays declared in one place (`features/session/kinds.ts`) —
   * this component renders whatever it is given, it does not know the server's enum.
   */
  kinds: ReadonlyArray<{ value: string; label: string }>
  /**
   * Called only when the user actually operates the Bodyweight checkbox.
   *
   * The checkbox is the one control in this row that is **not** `register`ed, and that is the whole
   * point: `register` on a checkbox writes the DOM's `checked` into form state at registration
   * time, so a freshly appended entry would carry an explicit `bodyweight: false` nobody chose.
   * Absent and `false` are different requests to the server — see `sanitizeExercise` — so the value
   * has to be able to stay absent until someone states it. `defaultChecked` renders whatever the
   * entry already carries; this callback is what states a new answer.
   */
  onBodyweightChange: (index: number, bodyweight: boolean) => void
  /** A lift's rows committed: the whole entry, normalised (`setRows.ts`). */
  onSetsChange: (index: number, next: RoutineExerciseDraft) => void
}

export default function ExerciseListItem({
  field,
  index,
  count,
  name,
  register,
  kind,
  onMove,
  onRemove,
  kinds,
  onBodyweightChange,
  onSetsChange,
  exercise, open, onOpen, rowRef, dragging, insertion, dragHandle, onKindChange,
}: ExerciseListItemProps) {
  const label = field.exerciseId == null ? (field.customName ?? 'Exercise') : (name ?? field.exerciseId)
  const rule = ruleFor({ ...exercise, kind })
  const short = { LINEAR: 'adds weight', DOUBLE: 'reps, then weight', TIME: 'adds time', PYRAMID: 'each set up', NONE: 'no rule' }[rule.rule]
  const rest = exercise.targetRestSeconds
  const figure = kind === 'STRENGTH' ? entryFigure(exercise) : `${exercise.targetSets ?? '—'} × ${exercise.targetDurationSeconds ?? '—'} s`
  const ruleText = rule.rule === 'LINEAR'
    ? `Adds weight once all sets reach ${rule.reps} reps${exercise.bodyweight ? ' (weight added to your body)' : ''}.`
    : rule.rule === 'DOUBLE'
      ? `Adds reps, then weight: reach ${rule.hi} reps in every set, then the next weight and back to ${rule.lo}.`
      : rule.rule === 'TIME'
        ? `Adds time: ${kind === 'HOLD' ? 5 : 60} s more once every set reaches ${rule.durationSeconds} s.`
        : rule.rule === 'PYRAMID'
          ? "Pyramid: once every set reaches its own reps, each set's weight goes up one step."
        : exercise.targetSetReps != null && kind === 'STRENGTH'
          ? 'No rule: each set has its own reps, so weights follow your last session, set by set.'
          : 'No rule: logs whatever you type.'
  const inputClass = `${TOUCH_MIN_CLASS} w-full border border-line-strong bg-surface px-3 text-ink`
  const restField = <Field label="Rest">{({ id }) => <select id={id} {...register(`exercises.${index}.targetRestSeconds`, { valueAsNumber: true })}
    aria-label="Target rest seconds" className={inputClass}>
    <option value="">Default</option>
    {[...new Set([0, 30, 60, 90, 120, 150, 180, 240, 300, ...(rest != null && Number.isFinite(rest) ? [rest] : [])])].sort((a, b) => a - b)
      .map((seconds) => <option key={seconds} value={seconds}>{seconds} s</option>)}
  </select>}</Field>
  return (
    <li ref={rowRef} className={`border-b border-line bg-surface ${dragging ? 'opacity-50' : ''} ${insertion ? 'border-t-2 border-t-accent' : ''}`}>
      <div className="flex min-h-16 items-center">
        <Button variant="ghost" aria-label={`Drag ${label}`} className="touch-none px-3" {...dragHandle}>⠿</Button>
        {/*
          `== null` (loose), the convention `web/src/lib/supersets.ts` documents: a by-name entry is
          `exerciseId: null` server-side, and `default-property-inclusion: non_null` drops the field
          from the response — so a pulled row carries `undefined` here, not `null`. A strict
          `=== null` was false for it, and the row fell through to `name ?? field.exerciseId`,
          rendering a blank label instead of the name the user typed.
        */}
        <button type="button" aria-label={`Edit ${label}`} aria-expanded={open} onClick={onOpen}
          className={`${TOUCH_MIN_CLASS} flex-1 py-3 text-left`}>
          <span className="block font-semibold">{label}</span>
          <span className="block text-xs text-ink-dim">{figure} · rest {rest == null || !Number.isFinite(rest) ? '—' : `${rest} s`} · {short}</span>
        </button>
        <span aria-hidden="true" className="px-4 text-ink-dim">{open ? '⌄' : '›'}</span>
      </div>
      {open && <div className="flex flex-col gap-4 px-5 pb-4">
        {kind === 'STRENGTH'
          ? <>
            <SetRowsField exercise={exercise} onChange={(next) => onSetsChange(index, next)} />
            <div className="grid grid-cols-2 gap-2">{restField}</div>
          </>
          : <div className="grid grid-cols-3 gap-2">
            <Field label="Sets">{({ id }) => <input id={id} {...register(`exercises.${index}.targetSets`, { valueAsNumber: true })}
              type="number" min={0} aria-label="Target sets" className={inputClass} />}</Field>
            <Field label="Time (s)">{({ id }) => <input id={id} {...register(`exercises.${index}.targetDurationSeconds`, { valueAsNumber: true })}
              type="number" aria-label="Target time seconds" className={inputClass} />}</Field>
            {restField}
          </div>}
        <p className="border-l-2 border-line-strong pl-3 text-sm text-ink-dim">{ruleText}</p>
        <div>
          <p className="mb-1 font-condensed text-xs uppercase tracking-widest text-ink-dim">Logged as</p>
          <div role="group" aria-label="Logged as" className="flex border border-line-strong">
            {kinds.map((option) => <Button key={option.value} variant="ghost" aria-pressed={kind === option.value}
              className={`flex-1 px-2 ${kind === option.value ? 'bg-raise text-ink' : ''}`}
              onClick={() => onKindChange(index, option.value as LoggingKind)}>{option.label}</Button>)}
          </div>
        </div>
        <label className={`${TOUCH_MIN_CLASS} flex items-center gap-2 text-sm`}>
          {/*
           * Deliberately NOT `register`ed, unlike every other input in this row. `register` on a
           * checkbox writes the DOM's `checked` into form state at mount, so an untouched entry
           * would submit `bodyweight: false` — which permanently suppresses the server's catalogue
           * seed (`RoutineExerciseResolver.withSeededBodyweight` seeds only when the field is
           * null), storing a pull-up as not-bodyweight and offering a barbell plate calculator for
           * it. Absence has to stay expressible until someone states an answer. See the
           * `onBodyweightChange` doc above. `should_omitBodyweight_when_aCatalogueEntryIsAdded
           * AndTheFlagIsNeverTouched` fails if this is tidied back to `register`.
           */}
          <input type="checkbox" aria-label="Bodyweight" defaultChecked={exercise.bodyweight === true}
            onChange={(event) => onBodyweightChange(index, event.target.checked)} />
          Bodyweight exercise
        </label>
        <Field label="Note">{({ id }) => <input id={id} {...register(`exercises.${index}.note`)}
          aria-label="Exercise note" className={inputClass} placeholder="Seat 4, pins at hole 7" />}</Field>
        <div className="flex items-center justify-between">
          <div className="flex gap-1">
            <Button variant="ghost" onClick={() => onMove(index, index - 1)} disabled={index === 0} aria-label="Move up">↑</Button>
            <Button variant="ghost" onClick={() => onMove(index, index + 1)} disabled={index === count - 1} aria-label="Move down">↓</Button>
          </div>
          <Button variant="ghost" className="text-warn" onClick={() => onRemove(index)} aria-label="Remove exercise">Remove</Button>
        </div>
      </div>}
    </li>
  )
}
