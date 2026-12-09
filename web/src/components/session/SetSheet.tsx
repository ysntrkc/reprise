import { useId, useRef, useState, type RefObject } from 'react'
import { defaultPerSide } from '../../features/session/kinds'
import { SET_NOTE_MAX, SET_TYPES } from '../../features/session/setTypes'
import type { SetDraft } from '../../features/session/types'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type SetSheetProps = {
  set: SetDraft
  equipment?: string | null
  /** "Squat · 80 kg × 5 · not logged yet" */
  caption: string
  returnFocus: RefObject<HTMLElement | null>
  /** Only the field that changed, so a write is never built from a stale copy of the other. */
  onChange: (patch: Partial<Pick<SetDraft, 'setType' | 'perSide' | 'note'>>) => void
  onClose: () => void
}

export default function SetSheet({ set, equipment, caption, returnFocus, onChange, onClose }: SetSheetProps) {
  const noteId = useId()
  const selectedType = useRef<HTMLInputElement>(null)
  const dumbbell = defaultPerSide(equipment)
  const [note, setNote] = useState(set.note ?? '')
  const number = set.setIndex + 1
  return <BottomSheet title={`Set ${number}`} stacked returnFocus={returnFocus} onClose={onClose}
    action={<Button variant="ghost" onClick={onClose}>Close</Button>}
    footer={<Button size="lg" className="w-full" onClick={onClose}>Done</Button>}>
    <p className="-mt-3 text-sm text-ink-dim">{caption}</p>
    <fieldset className="flex flex-col border border-line">
      <legend className="sr-only">Set type</legend>
      {SET_TYPES.map(({ value, glyph, name, says }) => <label key={value}
        className={`${TOUCH_MIN_CLASS} grid cursor-pointer grid-cols-[2rem_1fr] items-center gap-x-3 border-t border-t-line px-3 py-2 first:border-t-0 has-[:checked]:bg-accent-tint has-[:focus-visible]:outline has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-accent`}>
        <input ref={set.setType === value ? selectedType : undefined} type="radio" name="set-type" className="sr-only" checked={set.setType === value}
          onChange={() => onChange({ setType: value })} />
        <span aria-hidden="true" className="font-condensed text-xl tabular-nums">{glyph ?? number}</span>
        <span className="font-semibold">{name}</span>
        <span className="col-start-2 text-sm text-ink-dim">{says}</span>
      </label>)}
    </fieldset>
    {(dumbbell || set.perSide) && <fieldset>
      <legend className="mb-2 text-xs uppercase tracking-widest text-ink-dim">Weight is</legend>
      <div className="grid grid-cols-2 divide-x divide-line-strong rounded-control border border-line-strong">
        {[{ value: true, label: 'Per hand' }, { value: false, label: 'Total' }].map(({ value, label }) => (
          <button key={label} type="button" aria-pressed={set.perSide === value}
            onClick={() => {
              if (set.perSide === value) return
              if (!dumbbell && !value) selectedType.current?.focus()
              onChange({ perSide: value })
            }}
            className={`${TOUCH_MIN_CLASS} px-2 text-sm font-semibold text-ink aria-pressed:bg-ink aria-pressed:text-ground`}>{label}</button>
        ))}
      </div>
    </fieldset>}
    <div className="flex flex-col gap-1">
      <label htmlFor={noteId} className="text-xs uppercase tracking-widest text-ink-dim">Note for this set</label>
      <textarea id={noteId} value={note} maxLength={SET_NOTE_MAX} rows={3} placeholder="Belt on, paused reps…"
        onChange={(event) => {
          const text = event.currentTarget.value.slice(0, SET_NOTE_MAX)
          setNote(text)
          onChange({ note: text === '' ? null : text })
        }}
        className="w-full border border-line-strong bg-transparent p-3 text-base" />
    </div>
  </BottomSheet>
}
