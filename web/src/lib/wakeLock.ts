export const WAKE_LOCK_PREFERENCE_KEY = 'reprise.wakeLock.enabled'

type WakeLockSentinelLike = { release: () => Promise<void> }

export type WakeLockCapableNavigator = {
  wakeLock?: { request: (type: 'screen') => Promise<WakeLockSentinelLike> }
}

export type WakeLock = {
  acquire: () => Promise<void>
  release: () => Promise<void>
  isHeld: () => boolean
}

/**
 * A thin wrapper over the Screen Wake Lock API that never throws at its caller.
 *
 * Between sets the phone locks, and getting back to the right exercise costs more taps than the
 * logging itself. Holding the screen awake for the length of a session is the fix, and it is also
 * what keeps the rest timer's tab alive.
 *
 * Every failure is quiet on purpose: the API is absent before iOS 16.4, and it rejects outright
 * when the document is hidden or the battery is low. None of those is something to interrupt a
 * user mid-session about — the phone simply behaves as it did before the feature existed.
 *
 * `acquire` is idempotent: calling it while a sentinel is already held is a no-op, because a
 * second sentinel would leak the first (nothing keeps a reference to release it). The real
 * browser drops its sentinel whenever the document hides, so a caller that wants the lock held
 * across a visibility round-trip must `release()` before calling `acquire()` again — see
 * `useWakeLock`, which does exactly that on `visibilitychange`.
 *
 * `acquire` and `release` both run through a single serial queue rather than touching `sentinel`
 * directly. Without it, two ordinary situations corrupt the shared field: a `release()` that
 * arrives while an `acquire()`'s `request()` call is still pending sees `sentinel === null` and
 * no-ops, so the sentinel that shows up moments later is never referenced again — held by the
 * browser, released by nobody. And two overlapping release-then-acquire sequences (back-to-back
 * `visibilitychange` firings) can each see a `null` sentinel and each issue their own `request()`,
 * orphaning whichever one loses the race. Queuing every operation behind the previous one's
 * settlement means a `release()` issued mid-`acquire()` runs *after* it and sees the sentinel it
 * produced, and two sequences can no longer interleave — each op still runs its own quick
 * `sentinel === null` check, just never concurrently with another op.
 */
export function createWakeLock(nav: WakeLockCapableNavigator): WakeLock {
  let sentinel: WakeLockSentinelLike | null = null
  let queue: Promise<void> = Promise.resolve()

  const enqueue = (op: () => Promise<void>): Promise<void> => {
    queue = queue.then(op, op)
    return queue
  }

  const acquireNow = async (): Promise<void> => {
    // A second sentinel would leak the first: nothing else holds a reference to release it.
    if (sentinel !== null || nav.wakeLock === undefined) return
    try {
      sentinel = await nav.wakeLock.request('screen')
    } catch {
      sentinel = null
    }
  }

  const releaseNow = async (): Promise<void> => {
    if (sentinel === null) return
    const held = sentinel
    sentinel = null
    try {
      await held.release()
    } catch {
      // Already released by the browser — the state we wanted either way.
    }
  }

  return {
    acquire: () => enqueue(acquireNow),
    release: () => enqueue(releaseNow),
    isHeld: () => sentinel !== null,
  }
}

export function isWakeLockEnabled(storage: Pick<Storage, 'getItem'>): boolean {
  // Default on: the annoyance it removes is the most repeated one on the gym floor, and a user who
  // minds the battery cost can turn it off.
  return storage.getItem(WAKE_LOCK_PREFERENCE_KEY) !== 'false'
}
