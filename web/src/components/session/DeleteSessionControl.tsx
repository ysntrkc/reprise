import { useState } from 'react'
import { useNavigate } from 'react-router'
import { db } from '../../db/schema'
import { deleteSession } from '../../features/session/writes'
import { TOUCH_MIN_CLASS } from '../ui/touch'

const DELETE_BUTTON_CLASS =
  `${TOUCH_MIN_CLASS} mt-4 w-full rounded border border-line p-3 text-ink-dim`

const CONFIRM_BUTTON_CLASS =
  `${TOUCH_MIN_CLASS} rounded border border-line px-3 py-2 text-warn disabled:text-ink-mute`

const CANCEL_BUTTON_CLASS = `${TOUCH_MIN_CLASS} rounded border border-line px-3 py-2`

type DeleteSessionControlProps = {
  sessionId: string
  onDeleted?: () => void
}

export default function DeleteSessionControl({ sessionId, onDeleted }: DeleteSessionControlProps) {
  const navigate = useNavigate()
  const [confirming, setConfirming] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const onDelete = async () => {
    setError(null)
    setDeleting(true)
    try {
      await deleteSession(db, sessionId, new Date().toISOString())
      onDeleted?.()
      void navigate('/sessions')
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'Could not delete session')
      setDeleting(false)
    }
  }

  if (!confirming) {
    return (
      <button
        type='button'
        onClick={() => setConfirming(true)}
        className={DELETE_BUTTON_CLASS}
      >
        Delete session
      </button>
    )
  }

  return (
    <div className='mt-4 flex flex-col gap-2 rounded border border-warn bg-raise p-3'>
      <p className='text-sm'>Delete this session? Its exercises and sets are deleted too.</p>
      {error != null && (
        <p role='alert' className='text-sm text-warn'>
          {error}
        </p>
      )}
      <div className='flex gap-2'>
        <button
          type='button'
          disabled={deleting}
          onClick={() => void onDelete()}
          className={CONFIRM_BUTTON_CLASS}
        >
          Confirm delete
        </button>
        <button
          type='button'
          onClick={() => {
            setConfirming(false)
            setError(null)
          }}
          className={CANCEL_BUTTON_CLASS}
        >
          Cancel
        </button>
      </div>
    </div>
  )
}
