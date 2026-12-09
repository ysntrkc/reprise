import { formatTime } from '../../features/stats/dates'
import { unsyncedMessage } from '../../features/stats/format'
import { STATS_MESSAGES, type StatsState } from '../../features/stats/status'
import Button from '../ui/Button'
import Skeleton from '../ui/Skeleton'

/** Above everything else on both screens: what is on screen is missing these sessions. */
export function UnsyncedNotice({ count }: { readonly count: number }) {
  if (count === 0) return null
  return (
    <p role="status" className="mb-3 border border-line bg-surface p-3 text-sm text-ink-dim">
      {unsyncedMessage(count)}
    </p>
  )
}

/**
 * What is on screen, and when it was true. A retry only where one would help: offline the query is
 * paused rather than failed, and resumes itself the moment the network returns.
 */
export function StaleNotice({
  since,
  failed,
  onRetry,
}: {
  readonly since: number
  readonly failed: boolean
  readonly onRetry: () => void
}) {
  return (
    <div className="mb-3 flex items-center justify-between gap-2 border border-line bg-surface p-3 text-sm text-ink-dim">
      <span>{`${failed ? "Couldn't refresh" : 'Offline'} · as of ${formatTime(since)}`}</span>
      {failed && (
        <Button variant="secondary" onClick={onRetry}>
          {STATS_MESSAGES.RETRY}
        </Button>
      )}
    </div>
  )
}

/** Everything spec §6 shows in place of data. Renders nothing once there is data. */
export function StatsFallback({
  state,
  onRetry,
}: {
  readonly state: StatsState<unknown>
  readonly onRetry: () => void
}) {
  if (state.kind === 'ready') return null
  if (state.kind === 'loading') return <Skeleton rows={3} />

  const message =
    state.kind === 'needs-connection'
      ? STATS_MESSAGES.NEEDS_CONNECTION
      : state.kind === 'not-found'
        ? STATS_MESSAGES.NOT_FOUND
        : state.message

  return (
    <div className="flex flex-col items-start gap-3 border border-line bg-surface p-4">
      <p className="text-base text-ink-dim">{message}</p>
      {state.kind === 'failed' && (
        <Button variant="secondary" onClick={onRetry}>
          {STATS_MESSAGES.RETRY}
        </Button>
      )}
    </div>
  )
}
