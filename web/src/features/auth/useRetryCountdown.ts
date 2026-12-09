import { useEffect, useState } from 'react'

function secondsUntil(deadline: number): number {
  return Math.max(0, Math.ceil((deadline - Date.now()) / 1_000))
}

export function useRetryCountdown(): { secondsLeft: number; start: (seconds: number) => void } {
  const [deadline, setDeadline] = useState<number | null>(null)
  const [secondsLeft, setSecondsLeft] = useState(0)

  useEffect(() => {
    if (deadline === null) return
    if (deadline <= Date.now()) {
      // A phone resumed after the deadline: release the button instead of leaving it stranded.
      setSecondsLeft(0)
      return
    }
    const timer = window.setInterval(() => {
      const remaining = secondsUntil(deadline)
      setSecondsLeft(remaining)
      if (remaining === 0) window.clearInterval(timer)
    }, 1_000)
    return () => window.clearInterval(timer)
  }, [deadline])

  return {
    secondsLeft,
    start(seconds) {
      const nextDeadline = Date.now() + Math.max(0, seconds) * 1_000
      setDeadline(nextDeadline)
      setSecondsLeft(secondsUntil(nextDeadline))
    },
  }
}
