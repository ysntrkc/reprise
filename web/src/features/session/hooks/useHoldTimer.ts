import { useCallback, useEffect, useState } from 'react'
import { elapsedSeconds, readHoldTimer, writeHoldTimer, type HoldTimerState } from '../holdTimer'

/** Pass null while the mirror is loading, then the live HOLD set ids; removing or completing the timed set discards its stored clock. */
export function useHoldTimer(validSetIds: readonly string[] | null) {
  const [timer, setTimer] = useState(() => validSetIds == null ? null : readHoldTimer(window.localStorage, validSetIds))
  const [hydrated, setHydrated] = useState(validSetIds != null)
  const [now, setNow] = useState(() => Date.now())
  const valid = timer != null && (validSetIds?.includes(timer.setId) ?? false)

  useEffect(() => {
    if (hydrated || validSetIds == null) return
    setTimer(readHoldTimer(window.localStorage, validSetIds))
    setNow(Date.now())
    setHydrated(true)
  }, [hydrated, validSetIds])

  useEffect(() => {
    if (validSetIds == null || timer == null || valid) return
    writeHoldTimer(window.localStorage, null)
    setTimer(null)
  }, [timer, valid, validSetIds])

  useEffect(() => {
    if (!valid) return undefined
    const handle = window.setInterval(() => setNow(Date.now()), 1000)
    const recompute = () => setNow(Date.now())
    document.addEventListener('visibilitychange', recompute)
    return () => {
      window.clearInterval(handle)
      document.removeEventListener('visibilitychange', recompute)
    }
  }, [valid])

  const save = useCallback((next: HoldTimerState | null) => {
    writeHoldTimer(window.localStorage, next)
    setTimer(next)
    setNow(Date.now())
  }, [])
  const start = useCallback((setId: string) => {
    if (validSetIds?.includes(setId)) save({ setId, startedAt: Date.now() })
  }, [save, validSetIds])
  const stop = useCallback((): { setId: string; durationSeconds: number } | null => {
    if (!valid || timer == null) return null
    const logged = { setId: timer.setId, durationSeconds: Math.max(1, elapsedSeconds(timer, Date.now())) }
    save(null)
    return logged
  }, [save, timer, valid])

  return {
    setId: valid ? timer.setId : null,
    elapsed: valid ? elapsedSeconds(timer, now) : 0,
    elapsedNow: () => valid ? elapsedSeconds(timer, Date.now()) : 0,
    start, stop,
  }
}
