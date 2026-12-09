import { useLiveQuery } from 'dexie-react-hooks'
import { useMemo, useRef, useState, type RefObject } from 'react'
import { useNavigate } from 'react-router'
import { db } from '../../db/schema'
import { exerciseHeading, useExerciseNames } from '../../features/exercise/hooks/useExerciseNames'
import {
  defaultRoutineName,
  routineFromSession,
  stripJava,
  type SessionRowData,
} from '../../features/routine/fromSession'
import { createRoutine } from '../../features/routine/writes'
import { entryFigure } from '../../features/routine/perSet'
import { formatTimerDuration } from '../../features/stats/format'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import Field from '../ui/Field'

type Props = {
  session: SessionRowData
  returnFocus: RefObject<HTMLElement | null>
  onClose: () => void
}

export function formatRoutineExerciseFigure(exercise: {
  targetSets?: number
  targetReps?: string
  targetSetReps?: string[]
  targetRestSeconds?: number
}): string {
  if (exercise.targetSets == null || exercise.targetSets <= 0) return '—'
  const repsPart = entryFigure(exercise)
  if (repsPart === '—') return repsPart
  const restPart =
    exercise.targetRestSeconds != null
      ? ` · rest ${formatTimerDuration(exercise.targetRestSeconds)}`
      : ''
  return `${repsPart}${restPart}`
}

export default function SaveAsRoutineSheet({ session, returnFocus, onClose }: Props) {
  const navigate = useNavigate()
  const nameInputRef = useRef<HTMLInputElement>(null)
  const pending = useRef(false)

  const [name, setName] = useState(() => defaultRoutineName(session))
  const [nameError, setNameError] = useState<string | undefined>()
  const [saving, setSaving] = useState(false)
  const [failure, setFailure] = useState(false)

  const placeId = (session.placeId as string | undefined) ?? null
  const place = useLiveQuery(
    async () => (placeId == null ? null : await db.places.get(placeId)),
    [placeId],
  )
  const placeName = typeof place?.data.name === 'string' ? place.data.name : null

  // The preview shows what Save writes: orderIndex order, lone superset members cleared.
  const composed = useMemo(() => routineFromSession(session, ''), [session])
  const exerciseIds = useMemo(
    () =>
      composed.exercises
        .map((e) => e.exerciseId)
        .filter((id): id is string => id != null),
    [composed.exercises],
  )
  const { catalogue, loaded } = useExerciseNames(exerciseIds)

  const handleSave = async () => {
    // Java's strip(), not trim(): the prefilled default must survive Save unchanged.
    const trimmed = stripJava(name)
    if (trimmed.length === 0) {
      setNameError('Give the routine a name.')
      nameInputRef.current?.focus()
      return
    }

    if (pending.current) return
    if (session.status !== 'COMPLETED') return

    pending.current = true
    setSaving(true)
    setFailure(false)

    try {
      const draft = routineFromSession(session, trimmed)
      const id = await createRoutine(db, draft, new Date().toISOString())
      void navigate(`/routines/${id}`, { state: { savedFromSession: session.performedOn } })
    } catch {
      setFailure(true)
      pending.current = false
      setSaving(false)
    }
  }

  const count = composed.exercises.length
  const eyebrow = `${count} exercise${count === 1 ? '' : 's'}${placeName ? ` · at ${placeName}` : ''}`

  return (
    <BottomSheet
      title="Save as routine"
      returnFocus={returnFocus}
      onClose={onClose}
      action={<Button variant="ghost" onClick={onClose}>Close</Button>}
      footer={
        <div className="flex gap-2">
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant="primary"
            size="lg"
            className="flex-1"
            disabled={saving}
            onClick={() => void handleSave()}
          >
            {saving ? 'Saving…' : 'Save routine'}
          </Button>
        </div>
      }
    >
      <div className="flex flex-col gap-4">
        <Field label="Name" error={nameError}>
          {({ id, describedBy }) => (
            <input
              ref={nameInputRef}
              id={id}
              type="text"
              maxLength={120}
              value={name}
              onChange={(e) => {
                setName(e.target.value)
                if (nameError) setNameError(undefined)
              }}
              onKeyDown={(e) => {
                if (e.key === 'Enter') {
                  e.preventDefault()
                  void handleSave()
                }
              }}
              aria-describedby={describedBy}
              aria-invalid={nameError !== undefined || undefined}
              className="min-h-touch min-w-0 rounded-control border border-line-strong bg-surface px-3 py-2 text-ink aria-invalid:border-warn"
            />
          )}
        </Field>

        <div>
          <p className="mb-1.5 font-condensed text-xs font-semibold uppercase tracking-[0.08em] text-ink-dim">
            {eyebrow}
          </p>
          <ul className="border-t border-line">
            {composed.exercises.map((entry) => {
              const isSuperset = entry.supersetGroup != null
              const figure = formatRoutineExerciseFigure(entry)
              const exerciseName = exerciseHeading(entry, catalogue, loaded)
              return (
                <li
                  key={entry.id}
                  className={`flex items-baseline justify-between gap-3 border-b border-line py-2 text-sm ${
                    isSuperset ? 'border-l-2 border-line-strong pl-3' : ''
                  }`}
                >
                  <span>
                    {exerciseName}
                    {entry.bodyweight && (
                      <span className="ml-1.5 text-xs text-ink-dim">bodyweight</span>
                    )}
                  </span>
                  <span className="font-condensed text-[15px] font-semibold whitespace-nowrap">
                    {figure}
                  </span>
                </li>
              )
            })}
          </ul>
        </div>

        <p className="text-[13px] leading-[18px] text-ink-dim">
          Sets, reps and rest come from your working sets; warm-ups are left out. Weights and hold or
          cardio times are not saved, so set those in the routine if you want them.
        </p>

        {failure && (
          <p role="alert" className="border-l-2 border-warn px-3 py-2 text-[13px] leading-[18px] text-warn">
            Could not save the routine on this phone. Try again.
          </p>
        )}
      </div>
    </BottomSheet>
  )
}
