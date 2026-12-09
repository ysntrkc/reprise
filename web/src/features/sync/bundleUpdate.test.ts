import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { inFlightSync } from '../../db/sync'
import { reloadOnWorkerTakeover, requestBundleUpdate, resetBundleUpdateThrottle } from './bundleUpdate'

function setServiceWorker(value: unknown): void {
  Object.defineProperty(window.navigator, 'serviceWorker', { value, configurable: true })
}

vi.mock('../../db/sync', () => ({ inFlightSync: vi.fn(() => null) }))
const inFlightSyncMock = vi.mocked(inFlightSync)

const original = Object.getOwnPropertyDescriptor(window.navigator, 'serviceWorker')

beforeEach(() => {
  vi.restoreAllMocks()
  resetBundleUpdateThrottle()
  inFlightSyncMock.mockReturnValue(null)
})

afterEach(() => {
  // jsdom defines no `serviceWorker`, so `original` is undefined and a bare restore would leave
  // every stub — including the final `undefined` — defined on navigator for the rest of the
  // environment. Harmless under per-file isolation, but a cleanup that does nothing is not one.
  if (original) Object.defineProperty(window.navigator, 'serviceWorker', original)
  else Reflect.deleteProperty(window.navigator, 'serviceWorker')
})

describe('requestBundleUpdate', () => {
  it('should_askTheRegistrationToCheckForANewWorker_when_oneIsRegistered', async () => {
    // given: the browser only checks for a worker update on navigation, and a single-page app
    // performs none — a tab left open can run a superseded bundle indefinitely. This is the nudge.
    const update = vi.fn().mockResolvedValue(undefined)
    setServiceWorker({ getRegistration: vi.fn().mockResolvedValue({ update }) })

    // when
    const asked = await requestBundleUpdate()

    // then
    expect(update).toHaveBeenCalledTimes(1)
    expect(asked).toBe(true)
  })

  it('should_reportThatItCouldNotAsk_when_noWorkerIsRegisteredYet', async () => {
    // given: the very first load, before registration resolves
    setServiceWorker({ getRegistration: vi.fn().mockResolvedValue(undefined) })

    // when / then: false is "nothing to nudge", not "the nudge failed"
    expect(await requestBundleUpdate()).toBe(false)
  })

  it('should_reportThatItCouldNotAsk_when_theBrowserHasNoServiceWorker', async () => {
    // given: a browser without support, or an insecure origin
    setServiceWorker(undefined)

    // when / then
    expect(await requestBundleUpdate()).toBe(false)
  })

  it('should_resolveFalseRatherThanReject_when_theUpdateCheckItselfFails', async () => {
    // given: `update()` hits the network and rejects offline — which is exactly when the sync that
    // triggers this is failing too. This runs inside the sync loop's last-resort handler, so a
    // rejection here would surface as an unhandled rejection and replace a diagnosable sync error
    // with a noisier unrelated one.
    setServiceWorker({
      getRegistration: vi.fn().mockResolvedValue({
        update: vi.fn().mockRejectedValue(new Error('offline')),
      }),
    })

    // when / then
    await expect(requestBundleUpdate()).resolves.toBe(false)
  })
})

describe('requestBundleUpdate throttling', () => {
  it('should_askOnlyOnce_when_calledRepeatedlyInsideTheThrottleWindow', async () => {
    // given: the stall persists across every 60s poll until a new bundle takes over, so an
    // unthrottled nudge puts a request for sw.js on the wire once a minute for the life of the
    // tab — and the comment at the call site rejects exactly that cadence as a reason to narrow.
    const update = vi.fn().mockResolvedValue(undefined)
    setServiceWorker({ getRegistration: vi.fn().mockResolvedValue({ update }) })

    // when: three polls in quick succession
    await requestBundleUpdate()
    await requestBundleUpdate()
    await requestBundleUpdate()

    // then
    expect(update).toHaveBeenCalledTimes(1)
  })

  it('should_askAgain_when_theThrottleWindowHasPassed', async () => {
    // given: a check that failed because the device was offline must not be the last one ever
    vi.useFakeTimers()
    try {
      const update = vi.fn().mockResolvedValue(undefined)
      setServiceWorker({ getRegistration: vi.fn().mockResolvedValue({ update }) })

      // when
      await requestBundleUpdate()
      vi.advanceTimersByTime(10 * 60_000 + 1)
      await requestBundleUpdate()

      // then
      expect(update).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('reloadOnWorkerTakeover', () => {
  function workerStub(controller: unknown) {
    const listeners: Record<string, (() => void)[]> = {}
    return {
      sw: {
        controller,
        addEventListener: (type: string, fn: () => void) => {
          ;(listeners[type] ??= []).push(fn)
        },
      },
      fire: (type: string) => (listeners[type] ?? []).forEach((fn) => fn()),
      count: (type: string) => (listeners[type] ?? []).length,
    }
  }

  it('should_reload_when_aNewerWorkerTakesControlOfThisPage', () => {
    // given: this is the half that was missing. `skipWaiting` + `clients.claim()` make the new
    // worker control fetches, but the document keeps running the module graph it already parsed —
    // so without this the tab stays on the old bundle and the feed stays stalled.
    const stub = workerStub({})
    setServiceWorker(stub.sw)
    const reload = vi.fn()

    // when
    reloadOnWorkerTakeover(reload)
    stub.fire('controllerchange')

    // then
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_reloadOnlyOnce_when_controlChangesRepeatedly', () => {
    // given: a reload that re-arms itself is a reload loop, and this app is the gym screen
    const stub = workerStub({})
    setServiceWorker(stub.sw)
    const reload = vi.fn()

    // when
    reloadOnWorkerTakeover(reload)
    stub.fire('controllerchange')
    stub.fire('controllerchange')

    // then
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_waitForAnInFlightSync_when_aWorkerTakesOverMidPush', async () => {
    // given: `push` POSTs and only then commits the transaction that clears the sent rows.
    // Unloading in that gap resends them with a stale baseVersion, and `push`'s own comment says
    // what that costs the user: a conflict over their own already-applied edit. Nothing in this
    // app reloaded by itself before, so only closing the tab could reach that window.
    const stub = workerStub({})
    setServiceWorker(stub.sw)
    let finish = (): void => {}
    inFlightSyncMock.mockReturnValue(
      new Promise((resolve) => {
        finish = () => resolve({ pushed: 1, pulled: 0, omittedTypes: [] })
      }),
    )
    const reload = vi.fn()

    // when: the worker takes over while that run is still going
    reloadOnWorkerTakeover(reload)
    stub.fire('controllerchange')
    await Promise.resolve()

    // then: held
    expect(reload).not.toHaveBeenCalled()

    // and: released once the run settles
    finish()
    await Promise.resolve()
    await Promise.resolve()
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_stillReload_when_theInFlightSyncFails', async () => {
    // given: a stalled run rejects with StaleBundleError — which is the very situation this exists
    // to end. Waiting for a run that rejects must not mean waiting forever.
    const stub = workerStub({})
    setServiceWorker(stub.sw)
    inFlightSyncMock.mockReturnValue(
      Promise.reject(new Error('stalled')),
    )
    const reload = vi.fn()

    // when
    reloadOnWorkerTakeover(reload)
    stub.fire('controllerchange')
    await Promise.resolve()
    await Promise.resolve()

    // then
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_adoptTheFirstChangeThenHealOnTheNext_when_thePageStartedUncontrolled', () => {
    // given: a first visit, a hard reload, or a registration still installing when this ran. The
    // first change is that document being claimed, not a new bundle — but refusing to listen at
    // all would leave such a tab unable to ever self-heal, which is the failure being removed.
    const stub = workerStub(null)
    setServiceWorker(stub.sw)
    const reload = vi.fn()

    // when: claimed, then genuinely replaced
    reloadOnWorkerTakeover(reload)
    stub.sw.controller = {}
    stub.fire('controllerchange')
    expect(reload).not.toHaveBeenCalled()

    stub.fire('controllerchange')

    // then
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_doNothing_when_theBrowserHasNoServiceWorker', () => {
    // given / when / then: must not throw on an insecure origin or an unsupporting browser
    setServiceWorker(undefined)
    expect(() => reloadOnWorkerTakeover(vi.fn())).not.toThrow()
  })
})
