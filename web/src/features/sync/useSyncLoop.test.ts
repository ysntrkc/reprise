import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { renderHook } from '@testing-library/react'
import { db } from '../../db/schema'
import { recordSyncFailure, runSync } from '../../db/sync'
import { StaleBundleError } from '../../db/sync'
import { requestBundleUpdate } from './bundleUpdate'
import { useSyncLoop } from './useSyncLoop'

vi.mock('../../db/sync', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../../db/sync')>()
  return { ...actual, runSync: vi.fn(actual.runSync), recordSyncFailure: vi.fn() }
})

vi.mock('./bundleUpdate', () => ({ requestBundleUpdate: vi.fn().mockResolvedValue(true) }))

const POLL_INTERVAL_MS = 60_000

/** The rejection handler runs on a microtask, no timer involved — a few turns is enough. */
async function flushMicrotasks(): Promise<void> {
  for (let i = 0; i < 5; i += 1) await Promise.resolve()
}

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

function setVisibility(value: DocumentVisibilityState) {
  Object.defineProperty(document, 'visibilityState', { value, configurable: true })
}

const runSyncMock = vi.mocked(runSync)
const recordSyncFailureMock = vi.mocked(recordSyncFailure)
const requestBundleUpdateMock = vi.mocked(requestBundleUpdate)

beforeEach(() => {
  vi.useFakeTimers()
  runSyncMock.mockReset()
  runSyncMock.mockResolvedValue(null)
  recordSyncFailureMock.mockReset()
  recordSyncFailureMock.mockResolvedValue(undefined)
  requestBundleUpdateMock.mockReset()
  requestBundleUpdateMock.mockResolvedValue(true)
  setOnline(true)
  setVisibility('visible')
})

afterEach(() => {
  vi.useRealTimers()
  setOnline(true)
  setVisibility('visible')
})

describe('useSyncLoop', () => {
  it('should_askForANewBundle_when_theSyncFailedBecauseThisOneIsTooOld', async () => {
    // given: the feed carries a type this bundle cannot read. `pull` stalls the cursor rather than
    // dropping the change, so nothing is lost — but the stall lasts until a newer bundle takes
    // over, and a tab left open never triggers the navigation that would fetch one. Telling the
    // user to reload works; asking the browser ourselves means they usually do not have to.
    runSyncMock.mockRejectedValue(new StaleBundleError())

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then: the failure is still recorded, so the settings screen explains the stall either way
    expect(requestBundleUpdateMock).toHaveBeenCalledTimes(1)
    expect(recordSyncFailureMock).toHaveBeenCalledTimes(1)
  })

  it('should_askForANewBundle_when_theServerWithheldATypeThisBundleCannotRead', async () => {
    // given: the sync *succeeded*. The server honoured `?types=` and filtered out a type this
    // bundle does not know, so nothing stalled and nothing failed — which is exactly the danger:
    // without this, a client left behind by a deploy syncs cleanly forever while an entire entity
    // type quietly never arrives. `omittedTypes` is the server saying so out loud.
    runSyncMock.mockResolvedValue({ pushed: 0, pulled: 3, omittedTypes: ['BODY_MEASUREMENT'] })

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then: the same remedy a stall gets, for the same cause
    expect(requestBundleUpdateMock).toHaveBeenCalledTimes(1)
    expect(recordSyncFailureMock).not.toHaveBeenCalled()
  })

  it('should_notAskForANewBundle_when_theServerWithheldNothing', async () => {
    // given: the ordinary successful run. Nudging here would put a request for sw.js on the wire
    // every 60 seconds for every healthy tab.
    runSyncMock.mockResolvedValue({ pushed: 0, pulled: 3, omittedTypes: [] })

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then
    expect(requestBundleUpdateMock).not.toHaveBeenCalled()
  })

  it('should_notAskForANewBundle_when_theSyncFailedForAnyOtherReason', async () => {
    // given: a network failure says nothing about the bundle's age. Checking on every failed sync
    // would put a request on the wire every 60s for a device that is simply offline.
    runSyncMock.mockRejectedValue(new Error('Failed to fetch'))

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then
    expect(requestBundleUpdateMock).not.toHaveBeenCalled()
    expect(recordSyncFailureMock).toHaveBeenCalledTimes(1)
  })

  it('should_syncOnce_when_mountedWhileOnline', () => {
    // given / when
    renderHook(() => useSyncLoop(true))

    // then
    expect(runSyncMock).toHaveBeenCalledTimes(1)
  })

  it('should_notSync_when_mountedWhileOffline', () => {
    // given
    setOnline(false)

    // when
    renderHook(() => useSyncLoop(true))

    // then
    expect(runSyncMock).not.toHaveBeenCalled()
  })

  it('should_sync_when_anOnlineEventFires', () => {
    // given
    renderHook(() => useSyncLoop(true))
    runSyncMock.mockClear()

    // when
    window.dispatchEvent(new Event('online'))

    // then
    expect(runSyncMock).toHaveBeenCalledTimes(1)
  })

  it('should_syncOnThePoll_when_theTabIsVisible', () => {
    // given
    renderHook(() => useSyncLoop(true))
    runSyncMock.mockClear()
    setVisibility('visible')

    // when
    vi.advanceTimersByTime(POLL_INTERVAL_MS)

    // then
    expect(runSyncMock).toHaveBeenCalledTimes(1)
  })

  it('should_syncOnEveryPoll_when_theTabStaysVisibleAcrossThreeIntervals', () => {
    // given: the mount sync already ran; clear it so this test counts only the polled runs
    renderHook(() => useSyncLoop(true))
    runSyncMock.mockClear()
    setVisibility('visible')

    // when: three poll intervals elapse — a one-shot timer would stop repeating after the first
    vi.advanceTimersByTime(POLL_INTERVAL_MS * 3)

    // then: the loop keeps trying, once per interval, not just once
    expect(runSyncMock).toHaveBeenCalledTimes(3)
  })

  it('should_notSyncOnThePoll_when_theTabIsHidden', () => {
    // given
    renderHook(() => useSyncLoop(true))
    runSyncMock.mockClear()
    setVisibility('hidden')

    // when
    vi.advanceTimersByTime(POLL_INTERVAL_MS)

    // then
    expect(runSyncMock).not.toHaveBeenCalled()
  })

  it('should_syncAgain_when_signingInAfterMount', () => {
    // given: the app mounts signed out — "app start" runs once here and finds no session, which is
    // a wasted attempt (the server answers 401) rather than a reason to never look again. Without a
    // trigger tied to sign-in itself, a user signing in on a fresh device saw nothing until the
    // 60-second poll — this is the fix for that gap.
    const { rerender } = renderHook(({ signedIn }) => useSyncLoop(signedIn), {
      initialProps: { signedIn: false },
    })
    runSyncMock.mockClear()

    // when: sign-in completes and the session becomes available
    rerender({ signedIn: true })

    // then
    expect(runSyncMock).toHaveBeenCalledTimes(1)
  })

  it('should_notSyncAgain_when_rerenderingWithoutASignInChange', () => {
    // given
    const { rerender } = renderHook(({ signedIn }) => useSyncLoop(signedIn), {
      initialProps: { signedIn: true },
    })
    runSyncMock.mockClear()

    // when: a re-render that does not flip signedIn — e.g. an unrelated parent update
    rerender({ signedIn: true })

    // then: no extra sync, because the effect never tore down and re-ran
    expect(runSyncMock).not.toHaveBeenCalled()
  })

  it('should_notSync_when_theUserSignsOut', () => {
    // given: a signed-in loop that has already synced once on mount
    const { rerender } = renderHook(({ signedIn }) => useSyncLoop(signedIn), {
      initialProps: { signedIn: true },
    })
    runSyncMock.mockClear()

    // when: the session ends
    rerender({ signedIn: false })

    // then: no further sync is attempted. `signOut` wipes every local table, and a sync racing
    // that wipe is a shape nobody has reasoned about — the trigger exists for a fresh sign-in,
    // which has a list to fill, not for a sign-out, which does not.
    expect(runSyncMock).not.toHaveBeenCalled()
  })

  it('should_notSync_when_anOnlineEventArrivesWhileSignedOut', () => {
    // given: a loop mounted signed out
    renderHook(() => useSyncLoop(false))
    runSyncMock.mockClear()

    // when: the network returns
    window.dispatchEvent(new Event('online'))

    // then: nothing is pushed on behalf of nobody
    expect(runSyncMock).not.toHaveBeenCalled()
  })

  it('should_recordTheFailure_when_runSyncRejects', async () => {
    // given: a pull with an empty outbox fails — nothing on screen would tell the user, so the
    // reason has to be persisted for a later screen to surface
    runSyncMock.mockRejectedValue(new Error('Failed to fetch'))

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then: the rejection's message is carried through to the recorded failure
    expect(recordSyncFailureMock).toHaveBeenCalledWith(db, 'Failed to fetch', expect.any(String))
  })

  it('should_logTheWriteFailure_when_recordingTheFailureAlsoRejects', async () => {
    // given: runSync failed, and the meta write that records it also fails — IndexedDB gone after
    // a signOut, storage quota. The loop's last-resort handler must swallow this into a log, not
    // raise an unhandled rejection.
    //
    // What pins that is the log assertion below, and only it. An earlier draft also registered a
    // `process.on('unhandledRejection')` spy and asserted it never fired; that assertion could not
    // fail. In the GREEN case the `.catch` consumes the rejection so it passes trivially, and in the
    // RED case the run stops at the log assertion before ever reaching it. It could not even catch
    // the one defect it was aimed at — a handler that logs and then rethrows — because this file
    // installs fake timers for the whole suite (`vi.useFakeTimers`), and node only reports an
    // unhandled rejection on a real event-loop turn that `flushMicrotasks` never yields. It was
    // removed rather than left in place: an assertion that cannot fail reads like coverage.
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {})
    runSyncMock.mockRejectedValue(new Error('Failed to fetch'))
    recordSyncFailureMock.mockRejectedValue(new Error('DatabaseClosedError'))

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then: the write rejection reached the log instead of escaping the handler
    expect(consoleError).toHaveBeenCalled()

    consoleError.mockRestore()
  })

  it('should_recordNoFailure_when_runSyncSucceeds', async () => {
    // given
    runSyncMock.mockResolvedValue({ pushed: 0, pulled: 0, omittedTypes: [] })

    // when
    renderHook(() => useSyncLoop(true))
    await flushMicrotasks()

    // then
    expect(recordSyncFailureMock).not.toHaveBeenCalled()
  })

  it('should_stopSyncing_when_unmounted', () => {
    // given: an online event fired and the poll interval elapsed, both after unmount
    const { unmount } = renderHook(() => useSyncLoop(true))
    runSyncMock.mockClear()

    // when
    unmount()
    window.dispatchEvent(new Event('online'))
    vi.advanceTimersByTime(POLL_INTERVAL_MS)

    // then
    expect(runSyncMock).not.toHaveBeenCalled()
  })
})
