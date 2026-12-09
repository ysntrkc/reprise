import { vi } from 'vitest'

export const PUSH_ENDPOINT = 'https://fcm.googleapis.com/fcm/send/abc'

type Options = {
  permission?: NotificationPermission
  /** What the permission prompt answers, when asked. */
  request?: NotificationPermission
  /** False when the browser holds no push subscription. */
  subscribed?: boolean
}

/**
 * Stands in for the parts of the browser that web push touches: `PushManager`, `Notification`
 * and a service worker registration. jsdom has none of them. Undo with `vi.unstubAllGlobals()` and
 * `removePushBrowser()`.
 */
export function installPushBrowser(options: Options = {}) {
  const state = { permission: options.permission ?? 'default' }
  const subscription = {
    endpoint: PUSH_ENDPOINT,
    toJSON: () => ({ endpoint: PUSH_ENDPOINT, keys: { p256dh: 'P256', auth: 'AUTH' } }),
    unsubscribe: vi.fn().mockResolvedValue(true),
  }
  const pushManager = {
    subscribe: vi.fn().mockResolvedValue(subscription),
    getSubscription: vi.fn().mockResolvedValue(options.subscribed === false ? null : subscription),
  }
  const registration = { pushManager }
  const requestPermission = vi.fn(() => {
    state.permission = options.request ?? 'granted'
    return Promise.resolve(state.permission)
  })
  vi.stubGlobal('PushManager', class {})
  vi.stubGlobal('Notification', {
    get permission() {
      return state.permission
    },
    requestPermission,
  })
  Object.defineProperty(navigator, 'serviceWorker', {
    configurable: true,
    value: { getRegistration: vi.fn().mockResolvedValue(registration), ready: Promise.resolve(registration) },
  })
  return { subscription, pushManager, requestPermission }
}

export function removePushBrowser(): void {
  Reflect.deleteProperty(navigator, 'serviceWorker')
}
