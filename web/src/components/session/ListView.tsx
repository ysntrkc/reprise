import { usePointerReorder } from '../../lib/usePointerReorder'
import { useWeightUnit } from '../../features/units/UnitProvider'
import { formatWeight, toDisplay, type WeightUnit } from '../../features/units/units'
import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { moveBlock, removeExercise, removeSet } from '../../features/session/edit'
import { groupAdjacent } from '../../lib/supersets'
import type { DraftUpdate, SessionDraft, SessionExerciseDraft } from '../../features/session/types'
import { formatDuration } from '../../features/stats/format'
import { entryFigure } from '../../features/routine/perSet'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type Props = {
  draft: SessionDraft
  title: string
  current: string | null
  heading: (exercise: SessionExerciseDraft) => string
  onFocus: (id: string) => void
  onDetail: (exercise: SessionExerciseDraft, button: HTMLButtonElement) => void
  onChange: (update: DraftUpdate) => void
  onRemove: (update: DraftUpdate, label: string) => void
  ledger: (exercise: SessionExerciseDraft) => ReactNode
  metadata?: ReactNode
  children: ReactNode
}

function planned(exercise: SessionExerciseDraft, unit: WeightUnit): string {
  if (exercise.targetSetReps != null) {
    const reps = entryFigure({ targetSetReps: exercise.targetSetReps })
    const weights = exercise.sets.map((s) => s.weightKg).filter((w): w is number => w != null)
    let weightPart = ''
    if (weights.length > 0) {
      const min = Math.min(...weights)
      const max = Math.max(...weights)
      const signed = exercise.bodyweight
      const prefixMin = signed && min > 0 ? '+' : ''
      const prefixMax = signed && max > 0 ? '+' : ''
      const formatted = min === max
        ? formatWeight(min, unit, { signed })
        : `${prefixMin}${toDisplay(min, unit)}–${prefixMax}${toDisplay(max, unit)} ${unit}`
      weightPart = ` · ${formatted}`
    }
    return `${reps}${weightPart} planned`
  }
  const first = exercise.sets[0]
  const sets = exercise.targetSets ?? (exercise.sets.length || '—')
  const duration = exercise.targetDurationSeconds ?? first?.durationSeconds
  const each = exercise.kind !== 'STRENGTH' && duration != null ? formatDuration(duration) : exercise.kind === 'HOLD' ? '—' : exercise.targetReps ?? first?.reps ?? '—'
  const weight = first?.weightKg ?? exercise.targetWeightKg
  return `${sets} × ${each}${exercise.kind === 'HOLD' || weight == null ? '' : ` · ${formatWeight(weight, unit, { signed: exercise.bodyweight })}`} planned`
}

export default function ListView({ draft, title, current, heading, onFocus, onDetail, onChange, onRemove, ledger, metadata, children }: Props) {
  const unit = useWeightUnit()
  const [editing, setEditing] = useState(false)
  const blocks = groupAdjacent(draft.exercises)
  const readOnly = draft.status === 'COMPLETED'
  const move = (from: number, to: number) => onChange((latest) => ({ ...latest, exercises: moveBlock(latest.exercises, from, to) }))
  const { drag, elements, cancelDrag, handleProps } = usePointerReorder(blocks.length, move)
  const completed = draft.exercises.flatMap((exercise) => exercise.sets).filter((set) => set.completed).length
  const total = draft.exercises.reduce((sum, exercise) => sum + exercise.sets.length, 0)
  return <div className="min-h-0 flex-1 px-5 pb-6">
    <Link to="/sessions" className={`${TOUCH_MIN_CLASS} inline-flex items-center text-sm text-ink-dim`}>← History</Link>
    <header className="flex items-center justify-between">
      <h1 className="text-xl font-semibold">{title}</h1>
      {!readOnly && <button type="button" onClick={() => { setEditing(!editing); cancelDrag() }} className={`${TOUCH_MIN_CLASS} px-3 text-sm text-ink-dim`}>{editing ? 'Done editing' : 'Edit'}</button>}
    </header>
    {metadata}
    <p className="mb-3 text-sm text-ink-dim">{completed} of {total} sets</p>
    {blocks.map((block, blockIndex) => <div key={block.exercises[0]!.id} data-testid="exercise-block"
      ref={(element) => { elements.current[blockIndex] = element }}
      className={`relative ${block.exercises.length > 1 ? 'mb-3 border-l-2 border-ink-dim pl-3' : ''} ${drag?.from === blockIndex ? 'opacity-60' : ''}`}>
      {drag?.insertion === blockIndex && <div role="separator" aria-label="Drop here" className="h-0.5 bg-accent" />}
      {block.exercises.length > 1 && <p className="py-2 text-xs uppercase tracking-widest text-ink-dim">Superset</p>}
      {block.exercises.map((exercise, memberIndex) => {
        const name = heading(exercise)
        const done = exercise.sets.filter((set) => set.completed).length
        const weights = exercise.sets.filter((set) => set.completed && set.weightKg != null).map((set) => set.weightKg!)
        const state = exercise.sets.length > 0 && done === exercise.sets.length ? 'Done' : exercise.id === current ? 'Now' : done > 0 ? 'Started' : ''
        return <section key={exercise.id} aria-label={name} className={`border-b border-b-line ${!readOnly && exercise.id === current ? 'border-l-4 border-l-accent bg-accent-tint' : 'bg-surface'}`}>
          {editing && !readOnly ? <>
            <div className="flex items-center gap-1 px-1">
              {memberIndex === 0 ? <>
                <button type="button" aria-label={`Drag block ${name}`} className={`${TOUCH_MIN_CLASS} cursor-grab touch-none px-2`}
                  {...handleProps(blockIndex)}>⠿</button>
              </> : <span className="w-11 shrink-0" />}
              <span className="min-w-0 flex-1 text-sm font-semibold">{name}</span>
              {memberIndex === 0 && <>
                <button type="button" aria-label={`Move ${name} up`} disabled={blockIndex === 0} onClick={() => move(blockIndex, blockIndex - 1)} className={`${TOUCH_MIN_CLASS} px-2 disabled:opacity-30`}>↑</button>
                <button type="button" aria-label={`Move ${name} down`} disabled={blockIndex === blocks.length - 1} onClick={() => move(blockIndex, blockIndex + 1)} className={`${TOUCH_MIN_CLASS} px-2 disabled:opacity-30`}>↓</button>
              </>}
              <button type="button" aria-label={`Remove ${name}`} onClick={() => onRemove((latest) => ({ ...latest, exercises: removeExercise(latest.exercises, exercise.id) }), name)} className={`${TOUCH_MIN_CLASS} px-2 text-warn`}>×</button>
            </div>
            <div className="pl-12 pr-2">{exercise.sets.map((set) => <div key={set.id} className="flex items-center justify-between border-t border-line text-sm text-ink-dim">
              <span>{set.setIndex + 1} · {set.weightKg == null ? '—' : formatWeight(set.weightKg, unit)} · {set.reps ?? set.durationSeconds ?? '—'}{set.completed ? ' · Logged' : ''}</span>
              <button type="button" aria-label={`Remove set ${set.setIndex + 1} of ${name}`}
                onClick={() => onRemove((latest) => ({ ...latest, exercises: latest.exercises.map((e) => e.id === exercise.id ? removeSet(e, set.id) : e) }), `Set ${set.setIndex + 1} of ${name}`)}
                className={`${TOUCH_MIN_CLASS} px-2 text-ink-dim`}>×</button>
            </div>)}</div>
          </> : <>
            <button type="button" onClick={(event) => readOnly ? onDetail(exercise, event.currentTarget) : onFocus(exercise.id)}
              className={`${TOUCH_MIN_CLASS} flex w-full items-center justify-between gap-2 px-4 py-3 text-left`}>
              <span><span className="block font-semibold">{name}</span><span className="block text-sm text-ink-dim">{done > 0 ? `${done} of ${exercise.sets.length} sets${weights.length > 0 ? ` · top ${formatWeight(Math.max(...weights), unit)}` : ''}` : planned(exercise, unit)}</span></span>
              <span className={`text-xs uppercase ${state === 'Now' ? 'text-accent-text' : 'text-ink-dim'}`}>{state}</span>
            </button>
            {(exercise.id === current || readOnly) && ledger(exercise)}
          </>}
        </section>
      })}
    </div>)}
    {drag?.insertion === blocks.length && <div role="separator" aria-label="Drop here" className="h-0.5 bg-accent" />}
    <div className="mt-4 grid gap-2">{children}</div>
  </div>
}
