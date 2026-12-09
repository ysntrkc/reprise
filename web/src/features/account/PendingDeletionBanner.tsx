import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { formatIsoDay } from '../stats/dates'
import { cancelDeletion } from './api'
import { ACCOUNT_PROFILE_KEY, useAccountProfile } from './queries'

export function formatUtcCalendarDay(dateStr: string): string {
  const utcDay = dateStr.includes('T')
    ? new Date(dateStr).toISOString().slice(0, 10)
    : dateStr.slice(0, 10)
  return formatIsoDay(utcDay)
}

type Props = {
  apiClient?: ApiClient
}

export default function PendingDeletionBanner({
  apiClient = api,
}: Props) {
  const queryClient = useQueryClient()

  const { data } = useAccountProfile(apiClient)
  const [cancelling, setCancelling] = useState(false)
  const [error, setError] = useState<string | null>(null)

  const deletionScheduledFor = data?.deletionScheduledFor
  if (deletionScheduledFor == null) return null

  const formattedDate = formatUtcCalendarDay(deletionScheduledFor)

  const handleCancel = async () => {
    setCancelling(true)
    setError(null)
    try {
      await cancelDeletion(apiClient)
      await queryClient.invalidateQueries({ queryKey: ACCOUNT_PROFILE_KEY })
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : 'the reason was not reported')
    } finally {
      setCancelling(false)
    }
  }

  const buttonClass =
    TOUCH_MIN_CLASS +
    ' inline-flex items-center justify-center ' +
    'rounded-control border border-line px-3 text-sm text-ink disabled:opacity-60'

  return (
    <aside className="border-b border-warn bg-raise px-5 py-2 text-[13px] text-ink">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="font-medium text-warn">
          Your account will be deleted on {formattedDate}.
        </p>
        <button
          type="button"
          disabled={cancelling}
          onClick={() => void handleCancel()}
          className={buttonClass}
        >
          {cancelling ? 'Cancelling…' : 'Cancel deletion'}
        </button>
      </div>
      {error !== null && (
        <p role="alert" className="mt-1 text-xs font-medium text-warn">
          {error}
        </p>
      )}
    </aside>
  )
}
