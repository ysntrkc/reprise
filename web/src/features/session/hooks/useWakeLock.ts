import { useEffect } from 'react'
import { createWakeLock, isWakeLockEnabled } from '../../../lib/wakeLock'

/**
 * Holds the screen awake while `active`, and takes the lock again every time the page becomes
 * visible.
 *
 * The re-acquisition is not defensive coding: the Screen Wake Lock API **drops** the lock whenever
 * the document hides. Without this the lock survives exactly until the first notification the user
 * glances at, and then stops working for the rest of the session with nothing to show why.
 *
 * `createWakeLock`'s `acquire()` is deliberately idempotent — calling it while a sentinel is
 * already held is a no-op, so a stale in-wrapper `sentinel` can never be leaked by a duplicate
 * call. That means a plain `lock.acquire()` here would do nothing on the second and later
 * `visibilitychange`, because the wrapper has no way to know the browser silently revoked the
 * sentinel it is still holding a reference to. So this handler releases first — which is always
 * safe, whether or not the browser already dropped the lock — and only then re-acquires, which
 * guarantees a fresh request every time rather than trusting stale local state.
 */
export function useWakeLock(active: boolean): void {
  useEffect(() => {
    if (!active || !isWakeLockEnabled(window.localStorage)) return undefined

    const lock = createWakeLock(navigator)
    void lock.acquire()

    const reacquire = () => {
      if (document.visibilityState !== 'visible') return
      void (async () => {
        await lock.release()
        await lock.acquire()
      })()
    }
    document.addEventListener('visibilitychange', reacquire)

    return () => {
      document.removeEventListener('visibilitychange', reacquire)
      void lock.release()
    }
  }, [active])
}
