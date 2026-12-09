import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import { api } from '../api/instance'
import type { ApiClient } from '../api/client'
import { db } from '../db/schema'
import RemindersSection from '../features/reminder/RemindersSection'
import { PUSH_SUBSCRIPTION_KEY } from '../features/reminder/subscribe'
import { installPushBrowser, removePushBrowser } from '../test-utils/pushBrowser'
import { SignOutControl } from './SignOutControl'

const { signOut, runSync } = vi.hoisted(() => ({ signOut: vi.fn(), runSync: vi.fn() }))
vi.mock('../db/tokens', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../db/tokens')>()),
  signOut,
}))
vi.mock('../db/sync', () => ({ runSync }))

beforeEach(async () => {
  vi.clearAllMocks()
  signOut.mockResolvedValue(undefined)
  runSync.mockResolvedValue(null)
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
  await db.outbox.clear()
  await db.deadLetters.clear()
})

afterEach(() => {
  vi.restoreAllMocks()
})

const renderControl = () => render(<SignOutControl />)

async function queueOneMutation() {
  await db.outbox.put({
    entityType: 'WORKOUT_SESSION',
    entityId: 's-1',
    operation: 'UPSERT',
    baseVersion: null,
    clientUpdatedAt: '2026-08-28T10:00:00Z',
    queuedAt: '2026-08-28T10:00:00Z',
  })
}

/** Click "Sign out" only once the pending count has resolved and the button is live. */
async function clickSignOut() {
  const button = await screen.findByRole('button', { name: 'Sign out' })
  await waitFor(() => expect(button).toBeEnabled())
  await userEvent.click(button)
}

describe('SignOutControl', () => {
  it('should_signOutWithoutAsking_when_nothingIsPending', async () => {
    // given: a confirmation on a lossless action only trains the user to dismiss confirmations.
    renderControl()

    // when
    await clickSignOut()

    // then
    expect(signOut).toHaveBeenCalled()
  })

  it('should_notSignOut_when_thePendingCountHasNotResolved', async () => {
    // given: the outbox count is held pending, so `pending` is still `undefined`. Treating that as
    // zero (the brief's `pending ?? 0`) would sign out with no confirmation and destroy unsent
    // work irreversibly. Same held-read pattern as SettingsPage's meta test.
    let releaseCount = () => {}
    const held = new Promise<void>((resolve) => {
      releaseCount = resolve
    })
    const realCount = db.outbox.count.bind(db.outbox)
    vi.spyOn(db.outbox, 'count').mockImplementation(
      (() => held.then(() => realCount())) as typeof db.outbox.count,
    )

    // when: an impatient click before the count is known
    renderControl()
    const button = await screen.findByRole('button', { name: 'Sign out' })
    await userEvent.click(button)

    // then: the most destructive action in the app is unreachable while the count is unknown
    expect(signOut).not.toHaveBeenCalled()
    expect(button).toBeDisabled()

    releaseCount()
  })

  it('should_nameTheCountAndNotSignOut_when_workIsPending', async () => {
    // given
    await queueOneMutation()
    renderControl()

    // when
    await clickSignOut()

    // then: signing out wipes every table, including the outbox — the user is told what that costs.
    expect(signOut).not.toHaveBeenCalled()
    expect(await screen.findByText(/1 unsent change/)).toBeInTheDocument()
  })

  it('should_countDeadLettersAsUnsentWork_when_someExist', async () => {
    // given: both the outbox and the dead letters are unsent user work.
    await db.deadLetters.add({
      entityType: 'ROUTINE',
      entityId: 'r-1',
      reason: 'MALFORMED',
      detail: 'bad',
      raisedAt: '2026-08-28T10:00:00Z',
    })
    renderControl()

    // when
    await clickSignOut()

    // then
    expect(await screen.findByText(/1 unsent change/)).toBeInTheDocument()
  })

  it('should_offerSyncFirst_when_workIsPendingAndTheDeviceIsOnline', async () => {
    // given
    await queueOneMutation()
    renderControl()

    // when
    await clickSignOut()

    // then: the overwhelmingly likely intent is to leave cleanly, one request away.
    expect(await screen.findByRole('button', { name: 'Sync now' })).toBeInTheDocument()
  })

  it('should_runSync_when_syncNowIsPressed', async () => {
    // given
    await queueOneMutation()
    renderControl()
    await clickSignOut()

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Sync now' }))

    // then
    expect(runSync).toHaveBeenCalled()
  })

  it('should_reportTheFailureAndNotSignOut_when_syncNowRejects', async () => {
    // given: a swallowed sync rejection would stop the spinner with nothing changed and no reason.
    runSync.mockRejectedValue(new Error('Network is down'))
    await queueOneMutation()
    renderControl()
    await clickSignOut()

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Sync now' }))

    // then: the reason is surfaced, nothing is destroyed, and the choice stays on screen
    expect(await screen.findByText(/Network is down/)).toBeInTheDocument()
    expect(signOut).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Sign out anyway' })).toBeInTheDocument()
  })

  it('should_notOfferSyncFirst_when_workIsPendingAndTheDeviceIsOffline', async () => {
    // given: offering a sync that cannot run would be a false promise.
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    await queueOneMutation()
    renderControl()

    // when
    await clickSignOut()

    // then
    expect(await screen.findByText(/1 unsent change/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Sync now' })).not.toBeInTheDocument()
  })

  it('should_signOut_when_theDestructiveConfirmationIsGiven', async () => {
    // given
    await queueOneMutation()
    renderControl()
    await clickSignOut()

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Sign out anyway' }))

    // then
    expect(signOut).toHaveBeenCalled()
  })

  it('should_leaveTheControlsUsableAndReportIt_when_signOutRejects', async () => {
    // given: a rejected `signOut` must not strand the page with every button disabled forever.
    signOut.mockRejectedValue(new Error('IndexedDB unavailable'))
    renderControl()

    // when
    await clickSignOut()

    // then: the reassurance comes first and is not conditional on the cause being an Error.
    // `signOut` is one atomic Dexie transaction (tokens.ts:46), so a rejection guarantees full
    // rollback — "nothing was deleted" is always true here, and on the one control that can destroy
    // a user's training history it is the first thing they need to read. The raw cause stays as
    // secondary detail.
    expect(await screen.findByText(/Nothing was deleted/)).toBeInTheDocument()
    expect(screen.getByText(/IndexedDB unavailable/)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sign out' })).toBeEnabled()
  })

  it('should_closeTheConfirmation_when_thePendingWorkDrainsToZero', async () => {
    // given: the confirmation is open over one pending change
    await queueOneMutation()
    renderControl()
    await clickSignOut()
    expect(await screen.findByText(/1 unsent change/)).toBeInTheDocument()

    // when: the work drains — a background sync poll, or the user's own "Sync now"
    await db.outbox.clear()

    // then: the dialog closes itself rather than standing as a red warning about zero work, and
    // it does NOT sign out automatically — a count reaching zero is not a tap.
    await waitFor(() => {
      expect(screen.queryByText(/unsent change/)).not.toBeInTheDocument()
    })
    expect(signOut).not.toHaveBeenCalled()
  })

  it('should_stayCancellable_when_aSyncIsInFlight', async () => {
    // given: `busy` is held for the whole "Sync now" round trip — `runSync` pushes and pulls, so on
    // a hanging network that is the full timeout. Cancel is pure `setConfirming(false)` and is safe
    // at any moment; disabling it leaves no lossless escape from the app's most destructive dialog.
    // `ExerciseDetailPage.tsx:89` sets the house precedent: it disables the confirm button only.
    runSync.mockReturnValue(new Promise(() => {}))
    await queueOneMutation()
    renderControl()
    await clickSignOut()
    await userEvent.click(await screen.findByRole('button', { name: 'Sync now' }))

    // when: the sync is still in flight and will never settle
    const cancel = screen.getByRole('button', { name: 'Cancel' })
    expect(cancel).toBeEnabled()
    await userEvent.click(cancel)

    // then: the user is out of the dialog, and nothing was destroyed getting there
    await waitFor(() => {
      expect(screen.queryByText(/unsent change/)).not.toBeInTheDocument()
    })
    expect(signOut).not.toHaveBeenCalled()
  })

  it('should_sayASyncIsAlreadyRunning_when_theMutexIsHeld', async () => {
    // given: `runSync` returns null rather than throwing when the mutex is already held, which is
    // whenever the 60-second `useSyncLoop` poll is mid-flight. A pressed button whose spinner stops
    // with nothing changed and no reason is the same silent no-op as a swallowed rejection.
    runSync.mockResolvedValue(null)
    await queueOneMutation()
    renderControl()
    await clickSignOut()

    // when
    await userEvent.click(await screen.findByRole('button', { name: 'Sync now' }))

    // then
    expect(await screen.findByText(/already running/i)).toBeInTheDocument()
    expect(signOut).not.toHaveBeenCalled()
  })
})

it('should_openAFocusTrappedSheet_when_unsentWorkNeedsConfirmation', async () => {
  await queueOneMutation()
  renderControl()
  await clickSignOut()
  expect(screen.getByRole('dialog', { name: 'Sign out?' })).toHaveAttribute('aria-modal', 'true')
  await userEvent.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Sign out' })).toHaveFocus()
})

describe('SignOutControl and push notifications', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
    removePushBrowser()
    localStorage.clear()
  })

  const reminderApi = () => vi.spyOn(api, 'request').mockResolvedValue(undefined)

  it('should_deleteTheStoredSubscriptionAndUnsubscribeBeforeWipingTheDevice_when_signingOut', async () => {
    // given: this device receives reminders for the account that is leaving
    const fakes = installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    const request = reminderApi()
    signOut.mockImplementation(() => {
      // the delete needs the tokens `signOut` clears, so it has to have been sent already
      expect(request).toHaveBeenCalledWith('/notifications/subscriptions/sub-1', { method: 'DELETE' })
      return Promise.resolve()
    })
    renderControl()

    // when
    await clickSignOut()

    // then
    await waitFor(() => expect(signOut).toHaveBeenCalled())
    expect(fakes.subscription.unsubscribe).toHaveBeenCalled()
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_stillSignOut_when_theSubscriptionCannotBeDeleted', async () => {
    // given: signing out offline
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    vi.spyOn(api, 'request').mockRejectedValue(new TypeError('Failed to fetch'))
    renderControl()

    // when
    await clickSignOut()

    // then
    await waitFor(() => expect(signOut).toHaveBeenCalled())
    expect(localStorage.getItem(PUSH_SUBSCRIPTION_KEY)).toBeNull()
  })

  it('should_showNotifyThisPhoneOff_when_anotherUserSignsInOnTheSameDevice', async () => {
    // given: the first user turned this phone on, then signed out
    installPushBrowser({ permission: 'granted' })
    localStorage.setItem(PUSH_SUBSCRIPTION_KEY, 'sub-1')
    reminderApi()
    const first = renderControl()
    await clickSignOut()
    await waitFor(() => expect(signOut).toHaveBeenCalled())
    first.unmount()

    // when: the next user opens Reminders, where an earlier user's schedule may already exist
    const reminder = { id: 'r1', daysOfWeek: [1], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true }
    const nextUsersApi = { request: vi.fn().mockResolvedValue([reminder]), download: vi.fn() } as unknown as ApiClient
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter>
          <RemindersSection apiClient={nextUsersApi} />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // then
    const phone = await screen.findByRole('switch', { name: 'Notify this phone' })
    await act(async () => {})
    expect(phone).toHaveAttribute('aria-checked', 'false')
  })
})
