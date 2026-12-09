import { useMemo, useRef, useState, type RefObject } from 'react'
import { useNavigate } from 'react-router'
import { db, type MirroredRow } from '../../db/schema'
import { exerciseHeading, useExerciseNames } from '../../features/exercise/hooks/useExerciseNames'
import { clearRoutineDraft, readRoutineDraft } from '../../features/routine/draft'
import type { SessionRowData } from '../../features/routine/fromSession'
import { planRoutineUpdate, routineChangedSince } from '../../features/routine/updateFromSession'
import { updateRoutine } from '../../features/routine/writes'
import BottomSheet from '../ui/BottomSheet'
import Button from '../ui/Button'
import { formatRoutineExerciseFigure } from './SaveAsRoutineSheet'

type Props = {
  session: SessionRowData
  /** The routine row as it was when the sheet opened; the shown merge and the version sent both come from it. */
  routine: MirroredRow
  returnFocus: RefObject<HTMLElement | null>
  onClose: () => void
}

const notice = 'border-l-2 px-3 py-2 text-[13px] leading-[18px]'

export default function UpdateRoutineSheet({ session, routine, returnFocus, onClose }: Props) {
  const navigate = useNavigate()
  const pending = useRef(false)
  const [saving, setSaving] = useState(false)
  const [failure, setFailure] = useState(false)
  const [hasDraft] = useState(() => readRoutineDraft(routine.id) != null)

  const name = typeof routine.data.name === 'string' ? routine.data.name : 'the routine'
  const plan = useMemo(() => planRoutineUpdate(routine.data, session), [routine, session])
  const stale = routineChangedSince(routine, session)
  const writable = !plan.unchanged && !plan.empty

  const exerciseIds = useMemo(
    () => [...plan.draft.exercises, ...plan.removed].map((e) => e.exerciseId).filter((id): id is string => id != null),
    [plan],
  )
  const { catalogue, loaded } = useExerciseNames(exerciseIds)

  const handleUpdate = async () => {
    if (pending.current || !writable) return
    pending.current = true
    setSaving(true)
    setFailure(false)
    try {
      await updateRoutine(db, routine.id, plan.draft, new Date().toISOString(), routine.version)
      // The local write keeps the version the draft was based on, so the editor could not tell it is stale.
      clearRoutineDraft(routine.id)
      void navigate(`/routines/${routine.id}`, { state: { updatedFromSession: session.performedOn } })
    } catch {
      setFailure(true)
      pending.current = false
      setSaving(false)
    }
  }

  const count = plan.draft.exercises.length

  return (
    <BottomSheet
      title={`Update ${name}`}
      returnFocus={returnFocus}
      onClose={onClose}
      action={<Button variant="ghost" onClick={onClose}>Close</Button>}
      footer={
        <div className="flex gap-2">
          <Button variant="secondary" onClick={onClose}>{writable ? 'Cancel' : 'Close'}</Button>
          {writable && (
            <Button variant="primary" size="lg" className="flex-1" disabled={saving} onClick={() => void handleUpdate()}>
              {saving ? 'Updating…' : 'Update routine'}
            </Button>
          )}
        </div>
      }
    >
      <div className="flex flex-col gap-4">
        {stale && writable && (
          <p className={`${notice} border-warn text-warn`}>
            {name} was changed after this session started. Updating replaces its exercise list with this session’s.
          </p>
        )}
        {hasDraft && writable && (
          <p className={`${notice} border-warn text-warn`}>
            You have unsaved edits to {name} from the routine editor. Updating discards them.
          </p>
        )}
        {plan.empty ? (
          <p className={`${notice} border-line-strong text-ink-dim`}>This session has no exercises, so it cannot update {name}.</p>
        ) : plan.unchanged ? (
          <p className={`${notice} border-line-strong text-ink-dim`}>This session followed {name} exactly. There is nothing to update.</p>
        ) : <>
          <div>
            <p className="mb-1.5 font-condensed text-xs font-semibold uppercase tracking-[0.08em] text-ink-dim">
              {name} after the update · {count} exercise{count === 1 ? '' : 's'}
            </p>
            <ul className="border-t border-line">
              {plan.draft.exercises.map((entry) => {
                const change = plan.changes[entry.id]
                return (
                  <li key={entry.id} className={`flex items-baseline justify-between gap-3 border-b border-line py-2 text-sm ${
                    entry.supersetGroup != null ? 'border-l-2 border-line-strong pl-3' : ''}`}>
                    <span>
                      {exerciseHeading(entry, catalogue, loaded)}
                      {change?.added === true && (
                        <span className="ml-1.5 border border-accent px-1.5 font-condensed text-[11px] font-semibold uppercase tracking-[0.08em] text-accent-text">New</span>
                      )}
                      {change?.added === false && (
                        <span className="block text-[13px] leading-[18px] text-accent-text">sets {change.setsFrom} → {change.setsTo}</span>
                      )}
                    </span>
                    <span className="font-condensed text-[15px] font-semibold whitespace-nowrap">{formatRoutineExerciseFigure(entry)}</span>
                  </li>
                )
              })}
            </ul>
          </div>
          {plan.removed.length > 0 && (
            <div>
              <p className="mb-0.5 font-condensed text-xs font-semibold uppercase tracking-[0.08em] text-ink-dim">Removed</p>
              <ul>
                {plan.removed.map((entry) => (
                  <li key={entry.id} className="py-1.5 text-sm text-ink-dim line-through">{exerciseHeading(entry, catalogue, loaded)}</li>
                ))}
              </ul>
            </div>
          )}
          <p className="text-[13px] leading-[18px] text-ink-dim">
            The order, supersets and number of sets follow this session. Reps, times, rest, starting weights and notes stay
            as they are in {name}; a new exercise takes them from this session. Weights are not written: your next session
            takes them from your history, as it does now.
          </p>
        </>}
        {failure && (
          <p role="alert" className={`${notice} border-warn text-warn`}>Could not update the routine on this phone. Try again.</p>
        )}
      </div>
    </BottomSheet>
  )
}
