import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import Field from '../../components/ui/Field'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { requestDeletion } from './api'
import { ACCOUNT_PROFILE_KEY, useAccountProfile } from './queries'

export const DELETION_CONSEQUENCES =
  'All your sessions, routines, measurements and symptoms will be permanently deleted 30 days ' +
  'after you confirm. You can cancel until then.'

type Props = {
  apiClient?: ApiClient
}

export default function DeletionControl({
  apiClient = api,
}: Props) {
  const queryClient = useQueryClient()
  const { data } = useAccountProfile(apiClient)

  const [confirming, setConfirming] = useState(false)
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const handleSubmit = async () => {
    setBusy(true)
    setError(null)
    try {
      await requestDeletion(apiClient, password)
      await queryClient.invalidateQueries({ queryKey: ACCOUNT_PROFILE_KEY })
      setConfirming(false)
      setPassword('')
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'the reason was not reported')
    } finally {
      setBusy(false)
    }
  }

  const buttonClass =
    TOUCH_MIN_CLASS +
    ' inline-flex items-center justify-center self-start ' +
    'rounded-control border border-warn px-4 font-semibold text-warn disabled:opacity-60'

  const controlClass =
    TOUCH_MIN_CLASS + ' rounded-control border border-line bg-surface px-2 text-sm text-ink'

  if (data?.deletionScheduledFor != null) {
    return (
      <p className="text-xs text-ink-dim">
        Your account is scheduled for deletion. Use Cancel deletion at the top of the screen to keep it.
      </p>
    )
  }

  if (!confirming) {
    return (
      <button
        type="button"
        onClick={() => setConfirming(true)}
        className={buttonClass}
      >
        Delete my account
      </button>
    )
  }

  return (
    <div className="flex flex-col gap-3">
      <p className="border border-warn bg-surface p-3 text-sm text-ink">
        {DELETION_CONSEQUENCES}
      </p>
      <Field label="Password">{({ id }) => (
        <input
          id={id}
          type="password"
          value={password}
          onChange={(event) => setPassword(event.target.value)}
          disabled={busy}
          autoComplete="current-password"
          className={controlClass}
        />
      )}</Field>
      <div className="flex items-center gap-2">
        <button
          type="button"
          disabled={busy}
          onClick={() => void handleSubmit()}
          className={buttonClass}
        >
          {busy ? 'Deleting…' : 'Delete my account'}
        </button>
        <button
          type="button"
          disabled={busy}
          onClick={() => {
            setConfirming(false)
            setError(null)
            setPassword('')
          }}
          className={`${TOUCH_MIN_CLASS} border border-line-strong px-4 text-ink`}
        >
          Cancel
        </button>
      </div>
      {error !== null && (
        <p role="alert" className="text-xs font-medium text-warn">
          {error}
        </p>
      )}
    </div>
  )
}
