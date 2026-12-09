import { describe, expect, it, vi } from 'vitest'
import { createWakeLock } from './wakeLock'

function fakeNavigator() {
  const release = vi.fn().mockResolvedValue(undefined)
  const request = vi.fn().mockResolvedValue({ release, released: false })
  return { nav: { wakeLock: { request } }, request, release }
}

/**
 * A `request()` that does not settle until `delayMs` has actually elapsed. A mock that resolves
 * instantly can never expose the two races below — by the time the caller's next statement runs,
 * the promise has already settled, so nothing is ever left "in flight" for a second caller to
 * observe. Real `navigator.wakeLock.request()` is genuinely async (it round-trips through the
 * OS), which is exactly what lets these races happen in production.
 */
function delayedNavigator(delayMs = 20) {
  const release = vi.fn().mockResolvedValue(undefined)
  const request = vi.fn(
    () =>
      new Promise<{ release: () => Promise<void>; released: boolean }>((resolve) => {
        setTimeout(() => resolve({ release, released: false }), delayMs)
      }),
  )
  return { nav: { wakeLock: { request } }, request, release }
}

describe('createWakeLock', () => {
  it('should_askForAScreenLock_when_acquired', async () => {
    // given
    const { nav, request } = fakeNavigator()

    // when
    await createWakeLock(nav).acquire()

    // then
    expect(request).toHaveBeenCalledWith('screen')
  })

  it('should_notAskTwice_when_acquiredWhileAlreadyHeld', async () => {
    // given
    const { nav, request } = fakeNavigator()
    const lock = createWakeLock(nav)

    // when
    await lock.acquire()
    await lock.acquire()

    // then: a second sentinel is a leak — the first can no longer be released
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('should_releaseTheSentinel_when_released', async () => {
    // given
    const { nav, release } = fakeNavigator()
    const lock = createWakeLock(nav)
    await lock.acquire()

    // when
    await lock.release()

    // then
    expect(release).toHaveBeenCalled()
    expect(lock.isHeld()).toBe(false)
  })

  it('should_doNothingQuietly_when_theBrowserHasNoWakeLockApi', async () => {
    // given a browser older than iOS 16.4
    const lock = createWakeLock({})

    // when
    const acquired = lock.acquire()

    // then: unsupported is not an error the user should be shown. The phone simply behaves as it
    // does today.
    await expect(acquired).resolves.toBeUndefined()
    expect(lock.isHeld()).toBe(false)
  })

  it('should_swallowARefusal_when_theBrowserDeniesTheRequest', async () => {
    // given: the request rejects when the document is hidden or the battery is low
    const nav = { wakeLock: { request: vi.fn().mockRejectedValue(new Error('NotAllowedError')) } }

    // when
    const acquired = createWakeLock(nav).acquire()

    // then
    await expect(acquired).resolves.toBeUndefined()
  })

  it('should_releaseTheSentinelThatArrives_when_releasedWhileAcquireIsStillPending', async () => {
    // given a request that has not resolved yet, simulating a slow OS-level grant
    const { nav, release } = delayedNavigator()
    const lock = createWakeLock(nav)
    const acquiring = lock.acquire()

    // when release is called before the pending acquire has settled
    const releasing = lock.release()
    await Promise.all([acquiring, releasing])

    // then the sentinel that eventually arrived is released, not held forever with nothing left
    // to reference it
    expect(release).toHaveBeenCalledTimes(1)
    expect(lock.isHeld()).toBe(false)
  })

  it('should_holdOnlyOneSentinel_when_releaseAndAcquireSequencesOverlap', async () => {
    // given a lock already held, and a request that resolves only after a delay each time —
    // mirroring two rapid-fire visibilitychange handlers, each doing release-then-acquire
    const { nav, request } = delayedNavigator(15)
    const lock = createWakeLock(nav)
    await lock.acquire()
    request.mockClear()

    // when two release-then-acquire sequences fire in quick succession
    const sequenceA = lock.release().then(() => lock.acquire())
    const sequenceB = lock.release().then(() => lock.acquire())
    await Promise.all([sequenceA, sequenceB])

    // then only one sentinel is ever outstanding — the loser of the race must not be an orphaned
    // second request nobody can release
    expect(request).toHaveBeenCalledTimes(1)
    expect(lock.isHeld()).toBe(true)
  })
})
