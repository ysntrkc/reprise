import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ProblemError, parseProblem } from '../../api/problem'
import {
  PUSH_SUBSCRIPTION_KEY,
  deviceSupport,
  isThisDeviceSubscribed,
  subscribeThisDevice,
  unsubscribeThisDevice,
} from './subscribe'
import { PUSH_ENDPOINT, installPushBrowser, removePushBrowser } from '../../test-utils/pushBrowser'

const ENDPOINT = PUSH_ENDPOINT
// A real key is 65 bytes; the code only has to decode base64url faithfully.
const SERVER_KEY = 'AQID_w' // bytes 1, 2, 3, 255

const IPHONE_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15'

const installBrowser = installPushBrowser
type Fakes = ReturnType<typeof installPushBrowser>

function client() {
  return { request: vi.fn(), publicRequest: vi.fn(), download: vi.fn() }
}

/** The server answers the key read, then the subscription post. */
function serverAnswers(api: ReturnType<typeof client>) {
  api.request.mockImplementation((path: string) => {
    if (path === '/notifications/vapid-key') return Promise.resolve({ publicKey: SERVER_KEY })
    if (path === '/notifications/subscriptions') return Promise.resolve({ id: 'sub-1' })
    return Promise.resolve(undefined)
  })
}

function setUserAgent(value: string) {
  vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(value)
}

beforeEach(() => {
  localStorage.clear()
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
})

afterEach(() => {
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  removePushBrowser()
  Reflect.deleteProperty(window, 'matchMedia')
  Reflect.deleteProperty(navigator, 'maxTouchPoints')
  localStorage.clear()
})

describe('deviceSupport', () => {
  it('should_beUnsupported_when_theBrowserHasNoPushManager', () => {
    // given: jsdom has neither PushManager nor a service worker

    // when / then
    expect(deviceSupport()).toBe('unsupported')
  })

  it('should_beSupported_when_pushAndServiceWorkersExist', () => {
    // given
    installBrowser()

    // when / then
    expect(deviceSupport()).toBe('supported')
  })

  it('should_needInstall_when_anIphoneIsInASafariTab', () => {
    // given: iOS hides PushManager outside the Home Screen app, so the tab looks merely "unsupported"
    setUserAgent(IPHONE_UA)

    // when / then
    expect(deviceSupport()).toBe('needs-install')
  })

  it('should_needInstall_when_anIpadReportsAsAMac', () => {
    // given
    vi.spyOn(navigator, 'platform', 'get').mockReturnValue('MacIntel')
    Object.defineProperty(navigator, 'maxTouchPoints', { configurable: true, value: 5 })

    // when / then
    expect(deviceSupport()).toBe('needs-install')
  })

  it('should_beSupported_when_theIphoneRunsFromTheHomeScreen', () => {
    // given
    installBrowser()
    setUserAgent(IPHONE_UA)
    Object.defineProperty(navigator, 'standalone', { configurable: true, value: true })

    // when / then
    expect(deviceSupport()).toBe('supported')
    Reflect.deleteProperty(navigator, 'standalone')
  })

  it('should_beSupported_when_theDisplayModeIsStandalone', () => {
    // given
    installBrowser()
    setUserAgent(IPHONE_UA)
    window.matchMedia = ((query: string) => ({ matches: query === '(display-mode: standalone)' })) as never

    // when / then
    expect(deviceSupport()).toBe('supported')
  })
})

describe('subscribeThisDevice', () => {
  it('should_returnUnsupportedWithoutAsking_when_thereIsNoPushManager', async () => {
    // given
    const api = client()

    // when / then
    expect(await subscribeThisDevice(api)).toBe('unsupported')
    expect(api.request).not.toHaveBeenCalled()
  })

  it('should_returnNeedsInstallWithoutAsking_when_anIphoneIsNotInstalled', async () => {
    // given
    setUserAgent(IPHONE_UA)
    const api = client()

    // when / then
    expect(await subscribeThisDevice(api)).toBe('needs-install')
    expect(api.request).not.toHaveBeenCalled()
  })

  it('should_askForPermissionBeforeAnyAwait_when_tapped', () => {
    // given: iOS only honours the prompt inside the tap's own task
    const fakes = installBrowser()
    const api = client()
    serverAnswers(api)

    // when: called, not awaited
    void subscribeThisDevice(api)

    // then: the prompt is already open, and nothing has been sent yet
    expect(fakes.requestPermission).toHaveBeenCalledTimes(1)
    expect(api.request).not.toHaveBeenCalled()
  })

  it('should_returnDeniedAndSendNothing_when_permissionIsRefused', async () => {
    // given
    const fakes = installBrowser({ request: 'denied' })
    const api = client()

    // when / then
    expect(await subscribeThisDevice(api)).toBe('denied')
    expect(fakes.pushManager.subscribe).not.toHaveBeenCalled()
    expect(api.request).not.toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_subscribeWithTheServerKeyAndStoreTheId_when_permissionIsGranted', async () => {
    // given
    const fakes = installBrowser()
    const api = client()
    serverAnswers(api)
    setUserAgent('TestAgent/1.0')

    // when
    const outcome = await subscribeThisDevice(api)

    // then
    expect(outcome).toBe('subscribed')
    const options = fakes.pushManager.subscribe.mock.calls[0]![0] as PushSubscriptionOptionsInit
    expect(options.userVisibleOnly).toBe(true)
    expect(options.applicationServerKey).toBeInstanceOf(Uint8Array)
    expect(Array.from(options.applicationServerKey as Uint8Array)).toEqual([1, 2, 3, 255])
    const post = api.request.mock.calls.find(([path]) => path === '/notifications/subscriptions')!
    expect(JSON.parse((post[1] as RequestInit).body as string)).toEqual({
      endpoint: ENDPOINT,
      keys: { p256dh: 'P256', auth: 'AUTH' },
      userAgent: 'TestAgent/1.0',
    })
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBe('sub-1')
  })

  it('should_returnDisabled_when_theServerHasNoPushKeys', async () => {
    // given
    const fakes = installBrowser()
    const api = client()
    api.request.mockRejectedValue(new ProblemError(parseProblem(403, { code: 'FEATURE_DISABLED' })))

    // when / then
    expect(await subscribeThisDevice(api)).toBe('disabled')
    expect(fakes.pushManager.subscribe).not.toHaveBeenCalled()
  })

  it('should_dropTheBrowserSubscriptionAndRethrow_when_theServerRefusesIt', async () => {
    // given
    const fakes = installBrowser()
    const api = client()
    api.request.mockImplementation((path: string) =>
      path === '/notifications/vapid-key'
        ? Promise.resolve({ publicKey: SERVER_KEY })
        : Promise.reject(new ProblemError(parseProblem(422, { detail: 'bad keys' }))),
    )

    // when / then
    await expect(subscribeThisDevice(api)).rejects.toThrow('bad keys')
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })
})

describe('isThisDeviceSubscribed', () => {
  it('should_beTrue_when_theIdIsStoredAndTheBrowserStillHoldsTheSubscription', async () => {
    // given
    installBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')

    // when / then
    expect(await isThisDeviceSubscribed()).toBe(true)
  })

  it('should_beFalse_when_noIdIsStored', async () => {
    // given
    installBrowser({ permission: 'granted' })

    // when / then
    expect(await isThisDeviceSubscribed()).toBe(false)
  })

  it('should_beFalse_when_thePermissionWasWithdrawn', async () => {
    // given
    installBrowser({ permission: 'denied' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')

    // when / then
    expect(await isThisDeviceSubscribed()).toBe(false)
  })

  it('should_beFalse_when_theBrowserDroppedTheSubscription', async () => {
    // given
    installBrowser({ permission: 'granted', subscribed: false })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')

    // when / then
    expect(await isThisDeviceSubscribed()).toBe(false)
  })
})

describe('unsubscribeThisDevice', () => {
  let fakes: Fakes
  beforeEach(() => {
    fakes = installBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
  })

  it('should_deleteTheServerRowUnsubscribeAndForgetTheId_when_turnedOff', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue(undefined)

    // when
    await unsubscribeThisDevice(api)

    // then
    expect(api.request).toHaveBeenCalledWith('/notifications/subscriptions/sub-1', { method: 'DELETE' })
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_stillUnsubscribeAndForgetTheId_when_theServerCallFails', async () => {
    // given: offline, say
    const api = client()
    api.request.mockRejectedValue(new TypeError('Failed to fetch'))

    // when
    await unsubscribeThisDevice(api)

    // then
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_stillForgetTheId_when_theBrowserRefusesToUnsubscribe', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue(undefined)
    fakes.subscription.unsubscribe.mockRejectedValue(new Error('gone'))

    // when
    await unsubscribeThisDevice(api)

    // then
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_skipTheServerCall_when_noIdIsStored', async () => {
    // given
    localStorage.removeItem(PUSH_SUBSCRIPTION_KEY)
    const api = client()

    // when
    await unsubscribeThisDevice(api)

    // then
    expect(api.request).not.toHaveBeenCalled()
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
  })
})

describe('unsubscribeThisDevice during sign-out', () => {
  it('should_neverThrow_when_everyStepFails', async () => {
    // given: no service worker at all, and a server that is down
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    const api = client()
    api.request.mockRejectedValue(new Error('down'))

    // when / then
    await expect(unsubscribeThisDevice(api)).resolves.toBeUndefined()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_giveUpWaiting_when_theServerNeverAnswers', async () => {
    // given: a request that hangs must not hold sign-out hostage
    vi.useFakeTimers()
    try {
      const fakes = installBrowser({ permission: 'granted' })
      localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
      const api = client()
      api.request.mockReturnValue(new Promise(() => {}))
      let done = false

      // when
      void unsubscribeThisDevice(api).then(() => {
        done = true
      })
      await vi.advanceTimersByTimeAsync(5_000)

      // then
      expect(done).toBe(true)
      expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
      expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
    } finally {
      vi.useRealTimers()
    }
  })
})

describe('push subscription recovery and deadlines', () => {
  it('should_returnDisabled_when_thePublicKeyIsEmpty', async () => {
    const browser = installBrowser()
    const api = client()
    api.request.mockResolvedValue({ publicKey: '' })
    expect(await subscribeThisDevice(api)).toBe('disabled')
    expect(browser.pushManager.subscribe).not.toHaveBeenCalled()
  })

  it('should_replaceTheOldSubscription_when_theVapidKeyChanged', async () => {
    const browser = installBrowser()
    const api = client()
    serverAnswers(api)
    browser.pushManager.subscribe.mockRejectedValueOnce(new DOMException('Key changed', 'InvalidStateError'))
    expect(await subscribeThisDevice(api)).toBe('subscribed')
    expect(browser.subscription.unsubscribe).toHaveBeenCalledOnce()
    expect(browser.pushManager.subscribe).toHaveBeenCalledTimes(2)
  })

  it('should_retryOnlyOnce_when_theReplacementAlsoFails', async () => {
    const browser = installBrowser()
    const api = client()
    serverAnswers(api)
    browser.pushManager.subscribe.mockRejectedValue(new DOMException('Key changed', 'InvalidStateError'))
    await expect(subscribeThisDevice(api)).rejects.toThrow('Key changed')
    expect(browser.pushManager.subscribe).toHaveBeenCalledTimes(2)
  })

  it('should_unsubscribeInParallelAndFinishWithinThreeSeconds_when_bothStepsHang', async () => {
    vi.useFakeTimers()
    try {
      const browser = installBrowser()
      const api = client()
      localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
      api.request.mockReturnValue(new Promise(() => {}))
      browser.subscription.unsubscribe.mockReturnValue(new Promise(() => {}))
      let done = false
      void unsubscribeThisDevice(api).then(() => { done = true })
      await vi.advanceTimersByTimeAsync(0)
      expect(browser.subscription.unsubscribe).toHaveBeenCalledOnce()
      await vi.advanceTimersByTimeAsync(3_000)
      expect(done).toBe(true)
    } finally {
      vi.useRealTimers()
    }
  })
})
