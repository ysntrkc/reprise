import { renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useWakeLock } from './useWakeLock'

const request = vi.fn()

function installFakeWakeLock() {
  request.mockResolvedValue({ release: vi.fn().mockResolvedValue(undefined) })
  Object.defineProperty(navigator, 'wakeLock', { value: { request }, configurable: true })
}

type TrackedSentinel = { release: ReturnType<typeof vi.fn> }

/**
 * A `request()` that resolves only after `delayMs`, and remembers every sentinel it ever handed
 * out. A mock that resolves instantly can never reproduce either race below — the point is to
 * catch a caller doing something (unmounting, firing a second visibilitychange) while a grant is
 * still in flight.
 */
function installDelayedTrackingWakeLock(delayMs: number) {
  const sentinels: TrackedSentinel[] = []
  request.mockImplementation(
    () =>
      new Promise((resolve) => {
        setTimeout(() => {
          const sentinel: TrackedSentinel = { release: vi.fn().mockResolvedValue(undefined) }
          sentinels.push(sentinel)
          resolve(sentinel)
        }, delayMs)
      }),
  )
  Object.defineProperty(navigator, 'wakeLock', { value: { request }, configurable: true })
  return sentinels
}

function wait(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

afterEach(() => {
  request.mockReset()
  window.localStorage.clear()
})

describe('useWakeLock', () => {
  it('should_holdTheScreen_when_aSessionIsOpen', async () => {
    // given
    installFakeWakeLock()

    // when
    renderHook(() => useWakeLock(true))

    // then
    await vi.waitFor(() => expect(request).toHaveBeenCalledWith('screen'))
  })

  it('should_notHoldTheScreen_when_theSessionIsBeingReadRatherThanLogged', async () => {
    // given
    installFakeWakeLock()

    // when
    renderHook(() => useWakeLock(false))

    // then: a completed session is not a reason to keep a phone awake
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(request).not.toHaveBeenCalled()
  })

  it('should_takeTheLockAgain_when_thePageIsHiddenAndShown', async () => {
    // given a lock held for an open session
    installFakeWakeLock()
    renderHook(() => useWakeLock(true))
    await vi.waitFor(() => expect(request).toHaveBeenCalledTimes(1))

    // when the user glances at a notification and comes back
    document.dispatchEvent(new Event('visibilitychange'))

    // then: the browser drops the lock whenever the page hides, so without re-acquiring here the
    // feature silently stops working after the first glance away
    await vi.waitFor(() => expect(request).toHaveBeenCalledTimes(2))
  })

  it('should_notHoldTheScreen_when_theUserHasTurnedItOff', async () => {
    // given
    installFakeWakeLock()
    window.localStorage.setItem('reprise.wakeLock.enabled', 'false')

    // when
    renderHook(() => useWakeLock(true))

    // then
    await new Promise((resolve) => setTimeout(resolve, 0))
    expect(request).not.toHaveBeenCalled()
  })

  it('should_releaseTheLock_when_unmountedWhileAcquireIsStillPending', async () => {
    // given a request that has not resolved yet, simulating a slow OS-level grant
    const sentinels = installDelayedTrackingWakeLock(20)
    const { unmount } = renderHook(() => useWakeLock(true))

    // when the component unmounts before the pending acquire settles
    unmount()
    await wait(40)

    // then the sentinel that eventually arrived was released, not leaked — nothing is left held
    expect(sentinels).toHaveLength(1)
    const stillHeld = sentinels.filter((sentinel) => sentinel.release.mock.calls.length === 0)
    expect(stillHeld).toHaveLength(0)
  })

  it('should_removeTheListener_when_unmountedAfterASettledAcquire', async () => {
    // given a lock already held
    const sentinels = installDelayedTrackingWakeLock(0)
    const { unmount } = renderHook(() => useWakeLock(true))
    await vi.waitFor(() => expect(sentinels).toHaveLength(1))

    // when the component unmounts
    unmount()
    await vi.waitFor(() => {
      const [sentinel] = sentinels
      expect(sentinel?.release).toHaveBeenCalledTimes(1)
    })

    // then a later visibilitychange must not trigger another request — the listener is gone
    document.dispatchEvent(new Event('visibilitychange'))
    await wait(10)
    expect(request).toHaveBeenCalledTimes(1)
  })

  it('should_holdAtMostOneSentinel_when_visibilityTogglesTwiceInQuickSuccession', async () => {
    // given a lock held via a request that resolves only after a delay, simulating overlapping
    // OS-level grants
    const sentinels = installDelayedTrackingWakeLock(15)
    renderHook(() => useWakeLock(true))
    await vi.waitFor(() => expect(sentinels).toHaveLength(1))

    // when the page hides and shows twice in quick succession (e.g. a fast app-switch and back)
    document.dispatchEvent(new Event('visibilitychange'))
    document.dispatchEvent(new Event('visibilitychange'))

    // then at most one sentinel is ever outstanding at once — never two held at the same time
    await wait(80)
    const outstanding = sentinels.filter((sentinel) => sentinel.release.mock.calls.length === 0)
    expect(outstanding.length).toBeLessThanOrEqual(1)
  })
})
