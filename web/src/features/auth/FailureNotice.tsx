import type { AuthFailure } from './authFailure'

interface FailureNoticeProps {
  readonly failure: AuthFailure | null
  readonly secondsLeft: number
  readonly networkSuffix?: string
}

function timeText(seconds: number): string {
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
}

export default function FailureNotice({ failure, secondsLeft, networkSuffix = '' }: FailureNoticeProps) {
  if (failure === null) return null
  if (failure.kind === 'rate') {
    if (secondsLeft === 0) return null
    return (
      <p role="alert" className="border-l-2 border-warn px-3 py-2 text-[13px] leading-[18px] text-warn">
        <span className="sr-only">Too many attempts. Please wait before trying again.</span>
        <span aria-hidden="true">Too many attempts. Try again in <span className="tabular-nums">{timeText(secondsLeft)}</span>.</span>
      </p>
    )
  }
  if (failure.kind === 'network') {
    return <p role="alert" className="border-l-2 border-warn px-3 py-2 text-[13px] leading-[18px] text-warn">Could not connect. Check your connection and try again.{networkSuffix && ` ${networkSuffix}`}</p>
  }
  return failure.fieldErrors.length === 0
    ? <p role="alert" className="border-l-2 border-warn px-3 py-2 text-[13px] leading-[18px] text-warn">{failure.detail}</p>
    : null
}
