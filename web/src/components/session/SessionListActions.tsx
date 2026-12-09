import type { MouseEvent } from 'react'
import { TOUCH_MIN_CLASS } from '../ui/touch'
import DeleteSessionControl from './DeleteSessionControl'

type Props = {
  sessionId: string
  readOnly: boolean
  saving: boolean
  onAdd: (event: MouseEvent<HTMLButtonElement>) => void
  onComplete: () => void
  onSymptom: () => void
  onDeleted: () => void
  onSaveAsRoutine?: (event: MouseEvent<HTMLButtonElement>) => void
  /** The source routine's name; with `onUpdateRoutine` it offers B2's update, first. */
  updateRoutineName?: string
  onUpdateRoutine?: (event: MouseEvent<HTMLButtonElement>) => void
}

export default function SessionListActions({
  sessionId, readOnly, saving, onAdd, onComplete, onSymptom, onDeleted, onSaveAsRoutine, updateRoutineName, onUpdateRoutine,
}: Props) {
  return <>
    {readOnly && onUpdateRoutine && updateRoutineName != null && (
      <button type="button" onClick={onUpdateRoutine}
        className="min-h-14 w-full border border-line-strong font-semibold">Update {updateRoutineName}</button>
    )}
    {readOnly && onSaveAsRoutine && (
      <button type="button" onClick={onSaveAsRoutine}
        className="min-h-14 w-full border border-line-strong font-semibold">Save as routine</button>
    )}
    {!readOnly && <>
      <button type="button" onClick={onAdd}
        className={`${TOUCH_MIN_CLASS} w-full border border-dashed border-line-strong text-ink-dim`}>
        Add exercise
      </button>
      <button type="button" disabled={saving} onClick={onComplete}
        className="min-h-14 w-full border border-line-strong font-semibold">Complete session</button>
    </>}
    <button type="button" onClick={onSymptom}
      className={`${TOUCH_MIN_CLASS} w-full border border-line px-3 text-left text-sm text-ink-dim`}>
      Record symptom for this session
    </button>
    <DeleteSessionControl sessionId={sessionId} onDeleted={onDeleted} />
  </>
}
