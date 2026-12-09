import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import type { ApiClient } from '../../api/client'
import type { components } from '../../api/types'
import { ProblemError, parseProblem } from '../../api/problem'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { installPushBrowser, removePushBrowser } from '../../test-utils/pushBrowser'
import type { Reminder } from './api'
import { SUBSCRIPTIONS_KEY } from './queries'
import RemindersSection from './RemindersSection'
import { PUSH_SUBSCRIPTION_KEY } from './subscribe'

const reminder: Reminder = {
  id: 'r1',
  daysOfWeek: [1, 3, 5],
  timeOfDay: '18:00',
  timeZone: 'Europe/Istanbul',
  enabled: true,
}
const IPHONE_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15'

type Subscription = components['schemas']['SubscriptionSummaryResponse']
const chrome = { id: 'sub-1', label: 'Chrome · Android', createdAt: '2026-11-03T12:00:00Z', lastSuccessAt: '2026-12-07T12:00:00Z' }
const firefox = { id: 'sub-2', label: 'Firefox · Windows', createdAt: '2026-10-12T12:00:00Z' }
type Server = {
  reminder: Reminder | null
  disabled?: boolean
  duplicateOnCreate?: boolean
  refuseEdits?: boolean
  subscriptions?: Subscription[]
  refuseSubscriptions?: boolean
  /** Runs as the server reads the browser list, after the request has left. */
  onListRead?: () => void
}
type Call = { path: string; method: string; body: unknown }

function fakeApi(server: Server) {
  const calls: Call[] = []
  let subscriptions = server.subscriptions ?? (localStorage.getItem(PUSH_SUBSCRIPTION_KEY) === chrome.id ? [chrome] : [])
  const respond = (path: string, init?: RequestInit): unknown => {
    const method = init?.method ?? 'GET'
    const body: unknown = init?.body === undefined ? undefined : JSON.parse(init.body as string)
    calls.push({ path, method, body })
    if (path === '/users/me') return { timezone: 'Europe/Istanbul' }
    if (server.disabled && path.startsWith('/notifications')) {
      throw new ProblemError(parseProblem(403, { detail: 'Reminders are not set up on this server', code: 'FEATURE_DISABLED' }))
    }
    if (path === '/notifications/vapid-key') return { publicKey: 'AQID_w' }
    if (path === '/notifications/subscriptions') {
      if (method === 'GET') {
        if (server.refuseSubscriptions) throw new ProblemError(parseProblem(403, { code: 'FEATURE_DISABLED' }))
        server.onListRead?.()
        return subscriptions
      }
      subscriptions = [...subscriptions, chrome]
      return { id: chrome.id }
    }
    if (path.startsWith('/notifications/subscriptions/') && method === 'DELETE') {
      subscriptions = subscriptions.filter(({ id }) => path !== `/notifications/subscriptions/${id}`)
      return undefined
    }
    if (path === '/notifications/test') return undefined
    if (path === '/notifications/reminders' && method === 'GET') return server.reminder === null ? [] : [server.reminder]
    if (path === '/notifications/reminders' && method === 'POST') {
      if (server.duplicateOnCreate) throw new ProblemError(parseProblem(409, { code: 'DUPLICATE_RESOURCE' }))
      server.reminder = { id: 'r-new', ...(body as Omit<Reminder, 'id'>) }
      return server.reminder
    }
    if (path.startsWith('/notifications/reminders/') && method === 'PATCH') {
      if (server.refuseEdits) {
        throw new ProblemError(parseProblem(400, { code: 'VALIDATION_FAILED', detail: 'Request contains invalid fields', errors: [{ field: 'timeZone', message: 'timeZone must be an IANA time zone' }] }))
      }
      server.reminder = { ...server.reminder!, ...(body as Partial<Reminder>) }
      return server.reminder
    }
    throw new Error(`unexpected ${method} ${path}`)
  }
  const request = vi.fn((path: string, init?: RequestInit) => {
    try {
      return Promise.resolve(respond(path, init))
    } catch (cause) {
      return Promise.reject(cause instanceof Error ? cause : new Error('request failed'))
    }
  })
  return { request, api: { request, download: vi.fn() } as unknown as ApiClient, calls }
}

const writes = (calls: Call[]) => calls.filter((call) => call.method !== 'GET')

function renderSection(server: Server) {
  const { api, calls, request } = fakeApi(server)
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>
        <RemindersSection apiClient={api} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { ...view, calls, request, queryClient }
}

function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

const weekly = () => screen.findByRole('switch', { name: 'Weekly reminders' })
const phone = () => screen.findByRole('switch', { name: 'Notify this phone' })

beforeEach(() => {
  localStorage.clear()
  setOnline(true)
})

afterEach(() => {
  act(() => setOnline(true))
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  removePushBrowser()
  localStorage.clear()
})

describe('Reminders page states', () => {
  it('should_sayTheBrowserCannotShowNotifications_when_pushIsUnsupported', async () => {
    // given: jsdom has no PushManager
    // when
    renderSection({ reminder })

    // then
    expect(await screen.findByText(/This browser cannot show notifications from Reprise/)).toBeInTheDocument()
    expect(await phone()).toHaveAttribute('aria-disabled', 'true')
    expect(screen.getByText('Not available here')).toBeInTheDocument()
  })

  it('should_linkToTheInstallPage_when_anIphoneIsNotOnTheHomeScreen', async () => {
    // given
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_UA)

    // when
    renderSection({ reminder })

    // then
    expect(await screen.findByText(/On iPhone, reminders only work in Reprise on your Home Screen/)).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Install on this phone' })).toHaveAttribute('href', '/settings/install')
    expect(await phone()).toHaveAttribute('aria-disabled', 'true')
  })

  it('should_explainHowToUnblock_when_permissionIsDenied', async () => {
    // given
    installPushBrowser({ permission: 'denied' })

    // when
    renderSection({ reminder })

    // then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Notifications are blocked for Reprise.'))
    expect(await phone()).toHaveAttribute('aria-disabled', 'true')
  })

  it('should_saySetupIsMissing_when_theServerHasNoPushKeys', async () => {
    // given
    installPushBrowser()

    // when
    renderSection({ reminder: null, disabled: true })

    // then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Reminders are not set up on this server.'))
    expect(screen.queryByRole('switch')).not.toBeInTheDocument()
  })

  it('should_showTheScheduleAndTestButton_when_remindersAreOnForThisPhone', async () => {
    // given
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')

    // when
    renderSection({ reminder })

    // then
    expect(await weekly()).toBeChecked()
    await waitFor(async () => expect(await phone()).toBeChecked())
    expect(screen.getByText('On for this phone')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Monday' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Tuesday' })).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByLabelText('Time')).toHaveValue('18:00')
    expect(screen.getByText('Istanbul time, from your account.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Send a test notification' })).toBeInTheDocument()
  })

  it('should_showTheExistingScheduleAndAnOffPhoneSwitch_when_anotherDeviceSavedIt', async () => {
    // given: this device never subscribed, so it has no stored id
    installPushBrowser({ permission: 'default' })

    // when
    const { calls } = renderSection({ reminder })

    // then
    expect(await weekly()).toBeChecked()
    expect(await phone()).not.toBeChecked()
    expect(screen.getByText('Turning this on asks to allow notifications.')).toBeInTheDocument()
    expect(screen.getByLabelText('Time')).toHaveValue('18:00')
    expect(writes(calls)).toEqual([])
  })

  it('should_sayItNeedsAConnection_when_offlineAndNothingWasLoaded', async () => {
    // given
    installPushBrowser()
    act(() => setOnline(false))

    // when
    renderSection({ reminder })

    // then
    expect(await screen.findByText(/Reminder changes need a connection/)).toBeInTheDocument()
    expect(screen.queryByRole('switch', { name: 'Weekly reminders' })).not.toBeInTheDocument()
  })
})

describe('Reminders page schedule', () => {
  beforeEach(() => {
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
  })

  it('should_patchOnlyEnabled_when_theWeeklySwitchIsTurnedOff', async () => {
    // given
    const { calls } = renderSection({ reminder })

    // when
    await userEvent.click(await weekly())

    // then
    await waitFor(() => expect(writes(calls)).toEqual([{ path: '/notifications/reminders/r1', method: 'PATCH', body: { enabled: false } }]))
    await waitFor(async () => expect(await weekly()).not.toBeChecked())
    expect(screen.queryByLabelText('Time')).not.toBeInTheDocument()
  })

  it('should_patchOnlyEnabled_when_theWeeklySwitchIsTurnedBackOn', async () => {
    // given
    const { calls } = renderSection({ reminder: { ...reminder, enabled: false } })

    // when
    await userEvent.click(await weekly())

    // then
    await waitFor(() => expect(writes(calls)).toEqual([{ path: '/notifications/reminders/r1', method: 'PATCH', body: { enabled: true } }]))
    expect(await screen.findByLabelText('Time')).toBeInTheDocument()
  })

  it('should_createTheReminderInTheAccountZone_when_firstTurnedOn', async () => {
    // given
    const { calls } = renderSection({ reminder: null })

    // when
    await userEvent.click(await weekly())

    // then
    await waitFor(() =>
      expect(writes(calls)).toEqual([
        {
          path: '/notifications/reminders',
          method: 'POST',
          body: { daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true },
        },
      ]),
    )
    expect(await screen.findByLabelText('Time')).toHaveValue('18:00')
  })

  it('should_reuseTheExistingReminder_when_theCreateIsADuplicate', async () => {
    // given: another device created it between this page's read and its tap
    const server: Server = { reminder: null, duplicateOnCreate: true }
    const { calls } = renderSection(server)
    const toggle = await weekly()
    server.reminder = { ...reminder, enabled: false }

    // when
    await userEvent.click(toggle)

    // then
    await waitFor(() => expect(writes(calls).at(-1)).toEqual({ path: '/notifications/reminders/r1', method: 'PATCH', body: { enabled: true } }))
  })

  it('should_patchTheDays_when_aDayIsPressed', async () => {
    // given
    const { calls } = renderSection({ reminder })

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Tuesday' }))

    // then
    await waitFor(() => expect(writes(calls)).toEqual([{ path: '/notifications/reminders/r1', method: 'PATCH', body: { daysOfWeek: [1, 2, 3, 5] } }]))
    await waitFor(() => expect(screen.getByRole('button', { name: 'Tuesday' })).toHaveAttribute('aria-pressed', 'true'))
  })

  it('should_keepOneDay_when_theLastIsPressed', async () => {
    // given
    const { calls } = renderSection({ reminder: { ...reminder, daysOfWeek: [3] } })

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Wednesday' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Keep at least one day')
    expect(writes(calls)).toEqual([])
  })

  it('should_patchTheTime_when_itIsChangedAndLeft', async () => {
    // given
    const { calls } = renderSection({ reminder })
    const time = await screen.findByLabelText('Time')

    // when
    fireEvent.change(time, { target: { value: '07:30' } })
    fireEvent.blur(time)

    // then
    await waitFor(() => expect(writes(calls)).toEqual([{ path: '/notifications/reminders/r1', method: 'PATCH', body: { timeOfDay: '07:30' } }]))
  })

  it('should_notSave_when_theTimeIsLeftUnchanged', async () => {
    // given
    const { calls } = renderSection({ reminder })
    const time = await screen.findByLabelText('Time')

    // when
    fireEvent.blur(time)

    // then
    expect(writes(calls)).toEqual([])
  })

  it('should_showTheServerReason_when_aSaveFails', async () => {
    // given
    renderSection({ reminder, refuseEdits: true })

    // when
    await userEvent.click(await weekly())

    // then: the switch is still on, because nothing was saved
    expect(await screen.findByRole('alert')).toHaveTextContent('timeZone must be an IANA time zone')
    expect(await weekly()).toBeChecked()
  })

  it('should_lockTheControlsAndSayWhy_when_theConnectionDrops', async () => {
    // given: loaded online
    const { calls } = renderSection({ reminder })
    const toggle = await weekly()

    // when
    act(() => setOnline(false))
    await userEvent.click(toggle)

    // then: the schedule stays visible, but nothing can be saved
    expect(await screen.findByText('Reminder changes need a connection.')).toBeInTheDocument()
    expect(toggle).toHaveAttribute('aria-disabled', 'true')
    expect(writes(calls)).toEqual([])
  })
})

describe('Notify this phone', () => {
  it('should_subscribeOnlyThisDeviceAndNeverSaveTheReminder_when_turnedOn', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'default' })
    const { calls } = renderSection({ reminder })

    // when
    await userEvent.click(await phone())

    // then
    await waitFor(() => expect(screen.getByText('On for this phone')).toBeInTheDocument())
    expect(fakes.requestPermission).toHaveBeenCalledTimes(1)
    expect(writes(calls).map((call) => `${call.method} ${call.path}`)).toEqual(['POST /notifications/subscriptions'])
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBe('sub-1')
    expect(await phone()).toBeChecked()
    expect(await screen.findByRole('button', { name: 'Remove Chrome · Android' })).toBeEnabled()
  })

  it('should_showTheBlockedMessage_when_permissionIsRefused', async () => {
    // given
    installPushBrowser({ permission: 'default', request: 'denied' })
    renderSection({ reminder })

    // when
    await userEvent.click(await phone())

    // then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Notifications are blocked for Reprise.'))
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_unsubscribeOnlyThisDevice_when_turnedOff', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    const { calls } = renderSection({ reminder })
    await waitFor(async () => expect(await phone()).toBeChecked())

    // when
    await userEvent.click(await phone())

    // then
    await waitFor(async () => expect(await phone()).not.toBeChecked())
    expect(writes(calls)).toEqual([{ path: '/notifications/subscriptions/sub-1', method: 'DELETE', body: undefined }])
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_showTheSetupMessage_when_theServerTurnsOutNotToBeSetUp', async () => {
    // given: the reminders read passed, then the key read is refused
    installPushBrowser({ permission: 'default' })
    const server: Server = { reminder }
    renderSection(server)
    const toggle = await phone()
    server.disabled = true

    // when
    await userEvent.click(toggle)

    // then
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent('Reminders are not set up on this server.'))
    expect(screen.getByRole('status')).toHaveFocus()
  })
})

describe('Send a test notification', () => {
  it('should_callTheTestRouteAndConfirm_when_pressed', async () => {
    // given
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    const { calls } = renderSection({ reminder })

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Send a test notification' }))

    // then
    expect(await screen.findByRole('status')).toHaveTextContent('Sent. It can take a few seconds to arrive.')
    expect(writes(calls)).toEqual([{ path: '/notifications/test', method: 'POST', body: undefined }])
  })

  it('should_beHidden_when_thisPhoneIsNotOn', async () => {
    // given
    installPushBrowser({ permission: 'default' })

    // when
    renderSection({ reminder })
    await weekly()

    // then
    expect(screen.queryByRole('button', { name: 'Send a test notification' })).not.toBeInTheDocument()
  })
})

describe('Reminder edit focus and rollback', () => {
  beforeEach(() => {
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
  })

  it('should_keepFocusAndGuardAnotherPress_when_aDaySaveIsPending', async () => {
    const { request } = renderSection({ reminder })
    const day = await screen.findByRole('button', { name: 'Tuesday' })
    await act(async () => {})
    let resolve!: (value: unknown) => void
    request.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    await userEvent.click(day)
    expect(day).not.toBeDisabled()
    expect(day).toHaveAttribute('aria-disabled', 'true')
    expect(day).toHaveFocus()
    await userEvent.click(day)
    expect(request.mock.calls.filter(([, init]) => init?.method === 'PATCH')).toHaveLength(1)
    await act(() => {
      resolve({ ...reminder, daysOfWeek: [1, 2, 3, 5] })
      return Promise.resolve()
    })
    expect(day).toHaveFocus()
    expect(day).toHaveAttribute('aria-disabled', 'false')
  })

  it('should_keepFocusAndGuardAnotherPress_when_aTestNotificationIsPending', async () => {
    const { request } = renderSection({ reminder })
    const button = await screen.findByRole('button', { name: 'Send a test notification' })
    let resolve!: (value: unknown) => void
    request.mockImplementationOnce(() => new Promise((done) => { resolve = done }))
    await userEvent.click(button)
    expect(button).not.toBeDisabled()
    expect(button).toHaveAttribute('aria-disabled', 'true')
    await userEvent.click(button)
    expect(request.mock.calls.filter(([path]) => path === '/notifications/test')).toHaveLength(1)
    await act(() => {
      resolve(undefined)
      return Promise.resolve()
    })
    expect(button).toHaveFocus()
  })

  it('should_restoreTheStoredTime_when_theTimeSaveFails', async () => {
    renderSection({ reminder, refuseEdits: true })
    const time = await screen.findByLabelText('Time')
    fireEvent.change(time, { target: { value: '07:30' } })
    fireEvent.blur(time)
    await screen.findByRole('alert')
    expect(screen.getByLabelText('Time')).toHaveValue('18:00')
  })
})

describe('Browsers that get reminders', () => {
  const heading = () => screen.queryByRole('heading', { name: 'Browsers that get reminders' })
  const date = (value: string) => new Date(value).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })
  const listReads = (calls: Call[]) => calls.filter(({ method, path }) => method === 'GET' && path === '/notifications/subscriptions')

  it('should_showLabelsAndDatesAndRemoveAnotherBrowser_when_theListIsPopulated', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, chrome.id)
    const { calls } = renderSection({ reminder, subscriptions: [chrome, firefox] })

    // when
    const remove = await screen.findByRole('button', { name: 'Remove Firefox · Windows' })

    // then
    expect(heading()).toBeInTheDocument()
    expect(screen.getByText(`This browser · Added ${date(chrome.createdAt)} · Last sent ${date(chrome.lastSuccessAt)}`)).toBeInTheDocument()
    expect(screen.getByText(`Added ${date(firefox.createdAt)} · Never sent`)).toBeInTheDocument()
    expect(remove).toHaveClass(TOUCH_MIN_CLASS)

    // when
    await userEvent.click(remove)

    // then
    await waitFor(() => expect(remove).not.toBeInTheDocument())
    expect(writes(calls)).toEqual([{ path: '/notifications/subscriptions/sub-2', method: 'DELETE', body: undefined }])
    expect(listReads(calls)).toHaveLength(2)
    expect(await phone()).toBeChecked()
    expect(fakes.subscription.unsubscribe).not.toHaveBeenCalled()
  })

  it('should_turnTheSwitchOffAndRefreshTheList_when_thisBrowserIsRemoved', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, chrome.id)
    const { calls } = renderSection({ reminder, subscriptions: [chrome] })

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Remove Chrome · Android' }))

    // then
    await waitFor(() => expect(heading()).not.toBeInTheDocument())
    expect(await phone()).not.toBeChecked()
    expect(fakes.subscription.unsubscribe).toHaveBeenCalledOnce()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
    expect(writes(calls)).toEqual([{ path: '/notifications/subscriptions/sub-1', method: 'DELETE', body: undefined }])
    expect(listReads(calls)).toHaveLength(2)
  })

  it('should_forgetAndUnsubscribeLocally_when_theServerNoLongerListsThisBrowser', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, chrome.id)

    // when
    const { calls } = renderSection({ reminder, subscriptions: [] })

    // then
    await waitFor(() => expect(fakes.subscription.unsubscribe).toHaveBeenCalledOnce())
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
    await waitFor(async () => expect(await phone()).not.toBeChecked())
    expect(writes(calls)).toEqual([])
    expect(heading()).not.toBeInTheDocument()
  })

  it('should_keepThisBrowser_when_anotherTabStoredItsIdAfterTheListWasRequested', async () => {
    // given: no id on file when the list leaves; another tab subscribes before it answers
    const fakes = installPushBrowser({ permission: 'granted' })
    const server: Server = {
      reminder,
      subscriptions: [],
      onListRead: () => localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-3'),
    }

    // when
    const { calls } = renderSection(server)
    await waitFor(() => expect(listReads(calls)).toHaveLength(1))
    await act(async () => {})
    await act(async () => {})

    // then: a list read before that id existed cannot prove it gone
    expect(fakes.subscription.unsubscribe).not.toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBe('sub-3')
  })

  it('should_hideTheListAndKeepTheLocalOptIn_when_theListReturns403', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, chrome.id)

    const server: Server = { reminder, subscriptions: [chrome] }
    const { calls, queryClient } = renderSection(server)
    expect(await screen.findByRole('button', { name: 'Remove Chrome · Android' })).toBeInTheDocument()

    // when
    server.refuseSubscriptions = true
    await act(() => queryClient.invalidateQueries({ queryKey: SUBSCRIPTIONS_KEY }))

    // then
    expect(listReads(calls)).toHaveLength(2)
    await waitFor(async () => expect(await phone()).toBeChecked())
    await waitFor(() => expect(heading()).not.toBeInTheDocument())
    expect(fakes.subscription.unsubscribe).not.toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBe(chrome.id)
  })

  it('should_hideTheCachedListAndKeepTheLocalOptIn_when_offline', async () => {
    // given
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, chrome.id)
    renderSection({ reminder, subscriptions: [chrome] })
    expect(await screen.findByRole('button', { name: 'Remove Chrome · Android' })).toBeInTheDocument()

    // when
    act(() => setOnline(false))

    // then
    expect(heading()).not.toBeInTheDocument()
    expect(await phone()).toBeChecked()
    expect(fakes.subscription.unsubscribe).not.toHaveBeenCalled()
  })
})
