import type { RefObject } from 'react'
import Button from '../ui/Button'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import BottomSheet from '../ui/BottomSheet'

type OptionsProps = {
  label: string
  options: string[]
  value: string | null
  onPick: (value: string | null) => void
}

/** Pressing the chosen option again clears it, as the equipment chips do. */
function Options({ label, options, value, onPick }: OptionsProps) {
  return (
    <ul aria-label={label}>
      {options.map((option) => (
        <li key={option}>
          <button type="button" aria-pressed={value === option} onClick={() => onPick(value === option ? null : option)}
            className={`${TOUCH_MIN_CLASS} flex w-full items-center justify-between border-b border-line px-1 text-left capitalize`}>
            {option}
            {value === option && <span aria-hidden="true" className="text-accent-text">✓</span>}
          </button>
        </li>
      ))}
    </ul>
  )
}

type MuscleSheetProps = {
  muscles: string[]
  value: string | null
  returnFocus: RefObject<HTMLButtonElement | null>
  onPick: (value: string | null) => void
  onClose: () => void
}

export function MuscleSheet({ muscles, value, returnFocus, onPick, onClose }: MuscleSheetProps) {
  return (
    <BottomSheet maxHeight="80dvh" title="Muscle" returnFocus={returnFocus} onClose={onClose}
      action={<Button variant="ghost" onClick={() => onPick(null)}>Any</Button>}>
      <Options label="Muscles" options={muscles} value={value} onPick={onPick} />
    </BottomSheet>
  )
}

type MoreSheetProps = {
  categories: string[]
  levels: string[]
  category: string | null
  level: string | null
  returnFocus: RefObject<HTMLButtonElement | null>
  onCategory: (value: string | null) => void
  onLevel: (value: string | null) => void
  onClose: () => void
}

export function MoreSheet({ categories, levels, category, level, returnFocus, onCategory, onLevel, onClose }: MoreSheetProps) {
  return (
    <BottomSheet maxHeight="80dvh" title="More filters" returnFocus={returnFocus} onClose={onClose}
      footer={<Button size="lg" className="w-full" onClick={onClose}>Show exercises</Button>}>
      <h3 className="mt-2 text-xs uppercase tracking-widest text-ink-dim">Category</h3>
      <Options label="Category" options={categories} value={category} onPick={onCategory} />
      <h3 className="mt-4 text-xs uppercase tracking-widest text-ink-dim">Level</h3>
      <Options label="Level" options={levels} value={level} onPick={onLevel} />
    </BottomSheet>
  )
}
