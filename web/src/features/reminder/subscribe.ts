import type { ApiClient } from '../../api/client'
import { inHomeScreenApp, onIosDevice } from '../../lib/installState'
import { getVapidPublicKey, isFeatureDisabled, registerSubscription, removeSubscription } from './api'

/** Device-local: which server row belongs to THIS browser's push subscription. */
export const PUSH_SUBSCRIPTION_KEY = 'reprise.push.subscriptionId'

export type DeviceSupport = 'supported' | 'unsupported' | 'needs-install'
export type SubscribeOutcome = 'subscribed' | 'denied' | DeviceSupport | 'disabled'

/** Longest sign-out or switch-off waits for server and browser cleanup together. */
const SERVER_WAIT_MS = 3_000

/**
 * Whether this browser can receive a push. iOS offers `PushManager` only inside the Home Screen
 * app, so the same missing API means "install it" there and "not possible" anywhere else; the iOS
 * check therefore comes first.
 */
export function deviceSupport(): DeviceSupport {
  if (onIosDevice() && !inHomeScreenApp()) return 'needs-install'
  return 'PushManager' in window && 'serviceWorker' in navigator && 'Notification' in window ? 'supported' : 'unsupported'
}

export function storedSubscriptionId(): string | null {
  try {
    return localStorage.getItem(PUSH_SUBSCRIPTION_KEY)
  } catch {
    return null
  }
}

function forgetSubscriptionId(): void {
  try {
    localStorage.removeItem(PUSH_SUBSCRIPTION_KEY)
  } catch {
    // blocked storage: nothing was stored
  }
}

function base64UrlToBytes(value: string): Uint8Array<ArrayBuffer> {
  const base64 = value.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(value.length / 4) * 4, '=')
  return Uint8Array.from(atob(base64), (char) => char.charCodeAt(0))
}

/** The registration, once a worker is active. `ready` never settles with none registered (dev). */
async function activeRegistration(): Promise<ServiceWorkerRegistration | undefined> {
  if ((await navigator.serviceWorker.getRegistration()) === undefined) return undefined
  return navigator.serviceWorker.ready
}

async function browserSubscription(): Promise<PushSubscription | null> {
  const registration = await navigator.serviceWorker?.getRegistration()
  return (await registration?.pushManager.getSubscription()) ?? null
}

/** Whether this device is currently set to receive: an id on file, permission still held, and the browser's own subscription alive. */
export async function isThisDeviceSubscribed(): Promise<boolean> {
  if (storedSubscriptionId() === null || deviceSupport() !== 'supported') return false
  if (Notification.permission !== 'granted') return false
  try {
    return (await browserSubscription()) !== null
  } catch {
    return false
  }
}

/**
 * Subscribes THIS browser and tells the server. The permission prompt is the first thing awaited:
 * iOS only honours it inside the tap that started it, and every await before it would spend that.
 * The server's own key is read after the prompt, which is why the page checks the server is set up
 * before offering the switch.
 */
export async function subscribeThisDevice(api: ApiClient): Promise<SubscribeOutcome> {
  const support = deviceSupport()
  if (support !== 'supported') return support
  const permission = await Notification.requestPermission()
  if (permission !== 'granted') return 'denied'

  let publicKey: string
  try {
    publicKey = await getVapidPublicKey(api)
  } catch (cause) {
    if (isFeatureDisabled(cause)) return 'disabled'
    throw cause
  }
  if (publicKey === '') return 'disabled'
  const registration = await activeRegistration()
  if (registration === undefined) return 'unsupported'

  const options = { userVisibleOnly: true, applicationServerKey: base64UrlToBytes(publicKey) }
  let subscription: PushSubscription
  try {
    subscription = await registration.pushManager.subscribe(options)
  } catch (cause) {
    if (!(cause instanceof DOMException) || cause.name !== 'InvalidStateError') throw cause
    await (await registration.pushManager.getSubscription())?.unsubscribe()
    subscription = await registration.pushManager.subscribe(options)
  }
  try {
    const { p256dh, auth } = subscription.toJSON().keys ?? {}
    if (p256dh === undefined || auth === undefined) throw new Error('The browser returned no push keys.')
    const id = await registerSubscription(api, {
      endpoint: subscription.endpoint,
      keys: { p256dh, auth },
      userAgent: navigator.userAgent.slice(0, 255),
    })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, id)
  } catch (cause) {
    // A browser subscription the server never heard of would only receive nothing, silently.
    await subscription.unsubscribe().catch(() => undefined)
    throw cause
  }
  return 'subscribed'
}

/** Settles when `work` does, or after `ms`; a failure is not this caller's to handle. */
async function settleWithin(work: Promise<unknown>, ms: number): Promise<void> {
  let timer: ReturnType<typeof setTimeout> | undefined
  const timeout = new Promise<void>((resolve) => {
    timer = setTimeout(resolve, ms)
  })
  await Promise.race([work.then(() => undefined, () => undefined), timeout])
  clearTimeout(timer)
}

/** Local-only safety net when a session ends without usable server credentials. */
export async function unsubscribeBrowserPush(): Promise<void> {
  forgetSubscriptionId()
  await settleWithin((async () => {
    await (await browserSubscription())?.unsubscribe()
  })(), SERVER_WAIT_MS)
}

/**
 * Turns this device off: forgets the id, deletes the server row, and drops the browser's
 * subscription. Never throws and never waits long on the network — sign-out runs this, and it must
 * work offline. The id is forgotten first so no later failure can leave the device claiming a
 * subscription; a server row that could not be deleted is pruned when its push service answers
 * "gone".
 */
export async function unsubscribeThisDevice(api: ApiClient): Promise<void> {
  const id = storedSubscriptionId()
  forgetSubscriptionId()
  await settleWithin(Promise.allSettled([
    id === null ? Promise.resolve() : removeSubscription(api, id),
    unsubscribeBrowserPush(),
  ]), SERVER_WAIT_MS)
}
