import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { OfflineError } from '../../api/offline'
import { ProblemError, parseProblem } from '../../api/problem'
import {
  createOrReuseReminder,
  createReminder,
  fetchAccountTimeZone,
  getVapidPublicKey,
  isFeatureDisabled,
  listReminders,
  patchReminder,
  registerSubscription,
  removeSubscription,
  sendTestNotification,
} from './api'

const reminder = { id: 'r1', daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true }
const draft = { daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul' }

function client() {
  return { request: vi.fn().mockResolvedValue(undefined), publicRequest: vi.fn(), download: vi.fn() }
}

const problem = (status: number, code?: string) =>
  new ProblemError(parseProblem(status, { detail: 'refused', code }))

beforeEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))
afterEach(() => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  vi.restoreAllMocks()
})

describe('reminder requests', () => {
  it('should_returnTheKey_when_theServerHasOne', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue({ publicKey: 'BKey' })

    // when / then
    expect(await getVapidPublicKey(api)).toBe('BKey')
    expect(api.request).toHaveBeenCalledWith('/notifications/vapid-key')
  })

  it('should_listReminders_when_requested', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue([reminder])

    // when / then
    expect(await listReminders(api)).toEqual([reminder])
    expect(api.request).toHaveBeenCalledWith('/notifications/reminders')
  })

  it('should_postTheDraft_when_creatingTheFirstReminder', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue(reminder)

    // when
    await createReminder(api, draft)

    // then
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/notifications/reminders')
    expect(init.method).toBe('POST')
    expect(JSON.parse(init.body as string)).toEqual({ ...draft, enabled: true })
  })

  it('should_sendOnlyTheChangedField_when_patching', async () => {
    // given
    const api = client()

    // when
    await patchReminder(api, 'r 1', { enabled: false })

    // then
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/notifications/reminders/r%201')
    expect(init.method).toBe('PATCH')
    expect(JSON.parse(init.body as string)).toEqual({ enabled: false })
  })

  it('should_refuseBeforeSending_when_offline', async () => {
    // given
    const api = client()
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })

    // when / then
    await expect(createReminder(api, draft)).rejects.toBeInstanceOf(OfflineError)
    await expect(patchReminder(api, 'r1', { enabled: true })).rejects.toBeInstanceOf(OfflineError)
    await expect(sendTestNotification(api)).rejects.toBeInstanceOf(OfflineError)
    expect(api.request).not.toHaveBeenCalled()
  })

  it('should_returnTheNewId_when_registeringASubscription', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue({ id: 'sub-1' })
    const body = { endpoint: 'https://fcm.googleapis.com/x', keys: { p256dh: 'P', auth: 'A' } }

    // when
    const id = await registerSubscription(api, body)

    // then
    expect(id).toBe('sub-1')
    const [path, init] = api.request.mock.calls[0] as [string, RequestInit]
    expect(path).toBe('/notifications/subscriptions')
    expect(init.method).toBe('POST')
    expect(JSON.parse(init.body as string)).toEqual(body)
  })

  it('should_failLoudly_when_theServerReturnsNoSubscriptionId', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue({})

    // when / then
    await expect(
      registerSubscription(api, { endpoint: 'e', keys: { p256dh: 'P', auth: 'A' } }),
    ).rejects.toThrow('did not return')
  })

  it('should_deleteBySubscriptionId_when_removing', async () => {
    // given
    const api = client()

    // when
    await removeSubscription(api, 'sub-1')

    // then
    expect(api.request).toHaveBeenCalledWith('/notifications/subscriptions/sub-1', { method: 'DELETE' })
  })

  it('should_postToTheTestRoute_when_sendingATestNotification', async () => {
    // given
    const api = client()

    // when
    await sendTestNotification(api)

    // then
    expect(api.request).toHaveBeenCalledWith('/notifications/test', { method: 'POST' })
  })

  it('should_readTheAccountZone_when_theProfileHasOne', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue({ timezone: 'Europe/Istanbul' })

    // when / then
    expect(await fetchAccountTimeZone(api)).toBe('Europe/Istanbul')
    expect(api.request).toHaveBeenCalledWith('/users/me')
  })

  it('should_returnNull_when_theProfileHasNoZone', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue({})

    // when / then
    expect(await fetchAccountTimeZone(api)).toBeNull()
  })
})

describe('createOrReuseReminder', () => {
  it('should_create_when_noReminderExists', async () => {
    // given
    const api = client()
    api.request.mockResolvedValue(reminder)

    // when / then
    expect(await createOrReuseReminder(api, draft)).toEqual(reminder)
    expect(api.request).toHaveBeenCalledTimes(1)
  })

  it('should_switchTheExistingOneOn_when_anotherDeviceCreatedItFirst', async () => {
    // given: the create is refused as a duplicate, so the account already has its one reminder
    const api = client()
    const existing = { ...reminder, enabled: false }
    api.request
      .mockRejectedValueOnce(problem(409, 'DUPLICATE_RESOURCE'))
      .mockResolvedValueOnce([existing])
      .mockResolvedValueOnce({ ...existing, enabled: true })

    // when
    const result = await createOrReuseReminder(api, draft)

    // then
    expect(result.enabled).toBe(true)
    const [path, init] = api.request.mock.calls[2] as [string, RequestInit]
    expect(path).toBe('/notifications/reminders/r1')
    expect(JSON.parse(init.body as string)).toEqual({ enabled: true })
  })

  it('should_rethrow_when_theCreateFailsForAnotherReason', async () => {
    // given
    const api = client()
    api.request.mockRejectedValue(problem(422))

    // when / then
    await expect(createOrReuseReminder(api, draft)).rejects.toBeInstanceOf(ProblemError)
    expect(api.request).toHaveBeenCalledTimes(1)
  })
})

describe('isFeatureDisabled', () => {
  it('should_beTrue_when_theServerHasNoPushKeys', () => {
    expect(isFeatureDisabled(problem(403, 'FEATURE_DISABLED'))).toBe(true)
  })

  it('should_beFalse_when_theRefusalIsSomethingElse', () => {
    expect(isFeatureDisabled(problem(403, 'FORBIDDEN'))).toBe(false)
    expect(isFeatureDisabled(problem(500))).toBe(false)
    expect(isFeatureDisabled(new Error('x'))).toBe(false)
  })
})
