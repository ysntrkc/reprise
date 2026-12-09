import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import { ProblemError } from '../../api/problem'
import type { components } from '../../api/types'

export type Reminder = Required<components['schemas']['ReminderResponse']>
export type ReminderDraft = { daysOfWeek: number[]; timeOfDay: string; timeZone: string }
export type ReminderPatch = Pick<components['schemas']['ReminderRequest'], 'daysOfWeek' | 'timeOfDay' | 'enabled'>
export type SubscriptionDraft = components['schemas']['CreateSubscriptionRequest']
type SubscriptionSummary = components['schemas']['SubscriptionSummaryResponse']
export type Subscription = Required<Pick<SubscriptionSummary, 'id' | 'label' | 'createdAt'>> & Pick<SubscriptionSummary, 'lastSuccessAt'>

export const REMINDER_NEEDS_CONNECTION = 'Reminder changes need a connection'

const json = (method: string, body: unknown): RequestInit => ({ method, body: JSON.stringify(body) })

/** With no push keys the vapid-key, subscription and test routes answer 403 `FEATURE_DISABLED`; the reminder routes do too on a server older than 55e R1. */
export function isFeatureDisabled(cause: unknown): boolean {
  return cause instanceof ProblemError && cause.problem.status === 403 && cause.problem.code === 'FEATURE_DISABLED'
}

export async function getVapidPublicKey(api: ApiClient): Promise<string> {
  const { publicKey } = await api.request<components['schemas']['VapidKeyResponse']>('/notifications/vapid-key')
  return publicKey ?? ''
}

/** At most one entry: an account has exactly one reminder. */
export function listReminders(api: ApiClient): Promise<Reminder[]> {
  return api.request<Reminder[]>('/notifications/reminders')
}

export async function createReminder(api: ApiClient, draft: ReminderDraft): Promise<Reminder> {
  requireOnline(REMINDER_NEEDS_CONNECTION)
  return api.request<Reminder>('/notifications/reminders', json('POST', { ...draft, enabled: true }))
}

export async function patchReminder(api: ApiClient, id: string, patch: ReminderPatch): Promise<Reminder> {
  requireOnline(REMINDER_NEEDS_CONNECTION)
  return api.request<Reminder>(`/notifications/reminders/${encodeURIComponent(id)}`, json('PATCH', patch))
}

/**
 * Creates the account's reminder. Another device may have created it first, which the server
 * answers 409; the existing one is then switched on instead, with its own days and time kept.
 */
export async function createOrReuseReminder(api: ApiClient, draft: ReminderDraft): Promise<Reminder> {
  try {
    return await createReminder(api, draft)
  } catch (cause) {
    if (!(cause instanceof ProblemError) || cause.problem.status !== 409) throw cause
    const existing = (await listReminders(api))[0]
    if (existing === undefined) throw cause
    return patchReminder(api, existing.id, { enabled: true })
  }
}

export function listSubscriptions(api: ApiClient): Promise<Subscription[]> {
  return api.request<Subscription[]>('/notifications/subscriptions')
}

export async function registerSubscription(api: ApiClient, draft: SubscriptionDraft): Promise<string> {
  const { id } = await api.request<components['schemas']['SubscriptionResponse']>(
    '/notifications/subscriptions',
    json('POST', draft),
  )
  if (id == null) throw new Error('The server did not return a subscription id.')
  return id
}

export async function removeSubscription(api: ApiClient, id: string): Promise<void> {
  await api.request(`/notifications/subscriptions/${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export async function sendTestNotification(api: ApiClient): Promise<void> {
  requireOnline(REMINDER_NEEDS_CONNECTION)
  await api.request('/notifications/test', { method: 'POST' })
}

/** The account's time zone, which is the one reminders are scheduled in. */
export async function fetchAccountTimeZone(api: ApiClient): Promise<string | null> {
  const me = await api.request<components['schemas']['UserResponse']>('/users/me')
  return me.timezone ?? null
}
