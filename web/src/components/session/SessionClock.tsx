import { useEffect, useState } from 'react'
import { useCorrectedClock } from '../../lib/clock'
import { formatTimerDuration } from '../../features/stats/format'
import type { SessionStatus } from '../../features/session/types'
import Icon from '../ui/Icon'

export type SessionClockSource = { status: SessionStatus; startedAt: string | null }

const plural = (count: number, noun: string) => `${count} ${noun}${count === 1 ? '' : 's'}`

/** Spoken in whole minutes: a per-second value would be noise, and `timer` is not a live region. */
function spoken(seconds: number): string {
  const hours = Math.floor(seconds / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  return hours > 0 ? `${plural(hours, 'hour')} ${plural(minutes, 'minute')}` : plural(minutes, 'minute')
}

/** Time since the session started, for a draft only; ticks once a second from the corrected clock. */
export default function SessionClock({ status, startedAt }: SessionClockSource) {
  const now = useCorrectedClock()
  const [, tick] = useState(0)
  const running = status === 'DRAFT' && startedAt != null
  useEffect(() => {
    if (!running) return
    const timer = setInterval(() => tick((count) => count + 1), 1000)
    return () => clearInterval(timer)
  }, [running])
  if (!running) return null
  const started = Date.parse(startedAt)
  if (Number.isNaN(started)) return null
  const seconds = Math.max(0, Math.floor((Date.parse(now()) - started) / 1000))
  return <span role="timer" aria-label={`Session time: ${spoken(seconds)}`}
    className="inline-flex min-h-touch items-center gap-1 px-1.5 font-condensed text-lg font-semibold tabular-nums text-ink-dim">
    <Icon name="timer" className="size-4" /><span>{formatTimerDuration(seconds)}</span>
  </span>
}
