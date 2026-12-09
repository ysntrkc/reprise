import { useCallback, useEffect, useRef, useState } from 'react'
import { readRestSound } from '../../../theme/preferences'
import { scheduleRestSound } from '../restSound'
import { adjust, pause, readRestTimer, remainingMs, resume, writeRestTimer, type RestTimerState } from '../restTimer'

export type RestTimer = {
  active: boolean
  remaining: number
  total: number
  running: boolean
  paused: boolean
  start: (seconds: number) => void
  stop: () => void
  adjust: (seconds: number) => void
  pause: () => void
  resume: () => void
}

export function useRestTimer(sessionId: string | undefined): RestTimer {
  const [stored, setTimer] = useState(() => readRestTimer(window.localStorage))
  const timer = stored?.sessionId === sessionId ? stored : null
  const [now, setNow] = useState(() => Date.now())
  const [returns, setReturns] = useState(0)
  const notified = useRef(timer != null && remainingMs(timer, now) === 0)
  const endsAt = timer?.endsAt ?? null

  useEffect(() => {
    setTimer(readRestTimer(window.localStorage))
    setNow(Date.now())
  }, [sessionId])

  useEffect(() => {
    if (endsAt == null || endsAt <= Date.now()) return undefined
    const handle = window.setInterval(() => {
      const current = Date.now()
      setNow(current)
      if (current >= endsAt) window.clearInterval(handle)
    }, 1000)
    return () => window.clearInterval(handle)
  }, [endsAt])

  useEffect(() => {
    const recompute = () => {
      setNow(Date.now())
      if (document.visibilityState === 'visible') setReturns((count) => count + 1)
    }
    document.addEventListener('visibilitychange', recompute)
    return () => document.removeEventListener('visibilitychange', recompute)
  }, [])

  // One tone per end instant: a new instant (±30, resume, a new rest) or no instant (pause, skip,
  // leaving) cancels the old one first, so a rest can never sound twice. Coming back to the page
  // books it again against the real end, because the audio clock stands still while the page is away.
  useEffect(() => {
    if (endsAt == null || endsAt <= Date.now() || !readRestSound()) return undefined
    return scheduleRestSound(endsAt, Date.now())
  }, [endsAt, returns])

  const remaining = timer == null ? 0 : Math.ceil(remainingMs(timer, now) / 1000)
  useEffect(() => {
    if (timer == null || remaining > 0 || notified.current) return
    notified.current = true
    try { navigator.vibrate?.(200) } catch { /* Vibration is optional on phones. */ }
  }, [remaining, timer])

  const save = useCallback((next: RestTimerState | null) => {
    writeRestTimer(window.localStorage, next)
    setTimer(next)
    setNow(Date.now())
  }, [])

  const start = useCallback((seconds: number) => {
    if (sessionId == null) return
    notified.current = false
    const totalMs = Math.max(0, seconds * 1000)
    save({ sessionId, endsAt: Date.now() + totalMs, remainingMs: null, totalMs })
  }, [save, sessionId])
  const stop = useCallback(() => { if (timer != null) save(null) }, [save, timer])
  const adjustTime = useCallback((seconds: number) => {
    const next = adjust(timer, seconds, Date.now())
    if (next != null && remainingMs(next, Date.now()) > 0) notified.current = false
    save(next)
  }, [save, timer])
  const pauseTime = useCallback(() => save(pause(timer, Date.now())), [save, timer])
  const resumeTime = useCallback(() => {
    const next = resume(timer, Date.now())
    if (next != null && remainingMs(next, Date.now()) > 0) notified.current = false
    save(next)
  }, [save, timer])

  return {
    active: timer != null, remaining, total: Math.ceil((timer?.totalMs ?? 0) / 1000),
    running: endsAt != null && remaining > 0, paused: timer?.remainingMs != null,
    start, stop, adjust: adjustTime, pause: pauseTime, resume: resumeTime,
  }
}
