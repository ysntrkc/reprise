import { useId, useState, type RefObject } from 'react'
import { useLiveQuery } from 'dexie-react-hooks'
import { Link } from 'react-router'
import { db } from '../../db/schema'
import { parseExercise, type CatalogueExercise } from '../../features/exercise/catalogue'
import { LOGGING_KINDS } from '../../features/session/kinds'
import type { SessionExerciseDraft } from '../../features/session/types'
import { Attribution } from '../exercise/Attribution'
import { ExerciseImages } from '../exercise/ExerciseImages'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import { TOUCH_MIN_CLASS } from '../ui/touch'

type ExerciseDetailSheetProps = {
  exercise: SessionExerciseDraft
  catalogue?: CatalogueExercise | null
  exerciseName: string
  readOnly: boolean
  returnFocus: RefObject<HTMLButtonElement | null>
  onExerciseChange: (exerciseId: string, patch: Partial<SessionExerciseDraft>) => void
  onRecordSymptom: (exercise: SessionExerciseDraft) => void
  onClose: () => void
}

export default function ExerciseDetailSheet({
  exercise, catalogue: suppliedCatalogue, exerciseName, readOnly, returnFocus, onExerciseChange, onRecordSymptom, onClose,
}: ExerciseDetailSheetProps) {
  const noteId = useId()
  // Typing lives in local state; the page's write is async and would otherwise make the caret jump.
  const [note, setNote] = useState(exercise.note ?? '')
  const catalogue = useLiveQuery(async () => {
    if (suppliedCatalogue !== undefined) return suppliedCatalogue
    if (exercise.exerciseId == null) return null
    const row = await db.exercises.get(exercise.exerciseId)
    return row == null ? null : parseExercise(row)
  }, [exercise.exerciseId, suppliedCatalogue])

  return <BottomSheet title={exerciseName} fullHeight stacked returnFocus={returnFocus} onClose={onClose}
    action={<Button variant="ghost" onClick={onClose}>Close</Button>}>
    {catalogue != null && <>
      <div className="flex gap-3 text-xs uppercase tracking-wide text-ink-dim">
        {catalogue.equipment != null && <span>{catalogue.equipment}</span>}
        {catalogue.level != null && <span>{catalogue.level}</span>}
      </div>
      {catalogue.primaryMuscles.length > 0 && <p className="text-sm text-ink-dim">
        {`Works ${catalogue.primaryMuscles.join(', ')}${catalogue.secondaryMuscles.length > 0 ? ` · also ${catalogue.secondaryMuscles.join(', ')}` : ''}`}
      </p>}
      <ExerciseImages name={exerciseName} paths={catalogue.imagePaths} source={catalogue.source} />
      {catalogue.instructions.length > 0 && <ol className="list-decimal space-y-3 pl-5 text-sm">
        {catalogue.instructions.map((instruction, index) => <li key={index}>{instruction}</li>)}
      </ol>}
      <Attribution exercise={catalogue} />
    </>}
    <div role="group" aria-label="Logged as">
      <p className="mb-2 text-xs uppercase tracking-widest text-ink-dim">Logged as</p>
      <div className="flex border border-line-strong">
        {LOGGING_KINDS.map(({ value, label }) => <button key={value} type="button" disabled={readOnly}
          aria-pressed={exercise.kind === value} onClick={() => onExerciseChange(exercise.id, { kind: value, ...(value !== 'STRENGTH' ? { targetSetReps: null } : {}) })}
          className={`${TOUCH_MIN_CLASS} flex-1 px-2 text-sm ${exercise.kind === value ? 'bg-surface text-ink' : 'text-ink-dim'}`}>{label}</button>)}
      </div>
    </div>
    <div className="flex flex-col gap-1">
      <label htmlFor={noteId} className="text-xs uppercase tracking-widest text-ink-dim">Note for this exercise</label>
      <textarea id={noteId} value={note} rows={3} disabled={readOnly} placeholder="Brace, knees out…"
        onChange={(event) => {
          const text = event.currentTarget.value
          setNote(text)
          onExerciseChange(exercise.id, { note: text === '' ? null : text })
        }}
        className="w-full border border-line-strong bg-transparent p-3 text-base disabled:text-ink-dim" />
    </div>
    <Button variant="secondary" onClick={() => onRecordSymptom(exercise)}>Record a symptom for {exerciseName}</Button>
    {exercise.exerciseId != null && <Link to={`/exercises/${exercise.exerciseId}`}
      className={`${TOUCH_MIN_CLASS} flex items-center justify-center text-sm text-ink-dim`}>Open in library</Link>}
  </BottomSheet>
}
