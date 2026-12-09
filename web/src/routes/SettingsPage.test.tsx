import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { act, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { db, SESSION_KEY, SYNC_META_KEY } from '../db/schema'
import { REMINDERS_KEY } from '../features/reminder/queries'
import SettingsPage, { MAX_SYNC_ERROR_LENGTH } from './SettingsPage'

const PULLED_AT = '2026-08-28T09:00:00Z'
const FAILED_AT = '2026-08-28T10:00:00Z'

beforeEach(async () => {
  await db.meta.clear()
  await db.session.clear()
  await db.outbox.clear()
  await db.deadLetters.clear()
  await db.session.put({
    key: SESSION_KEY,
    user: { email: 'lifter@example.com' },
    accessToken: 'a',
    refreshToken: 'r',
  })
})

afterEach(() => {
  vi.restoreAllMocks()
})

const renderPage = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter>
        <SettingsPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )

describe('SettingsPage account', () => {
  it('should_showTheSignedInEmail_when_aSessionExists', async () => {
    // given / when
    renderPage()

    // then
    expect(await screen.findByText('lifter@example.com')).toBeInTheDocument()
  })

  it('should_sayNobodyIsSignedIn_when_thereIsNoSession', async () => {
    // given: the session read resolves to nobody
    await db.session.clear()

    // when
    renderPage()

    // then
    expect(await screen.findByText('Not signed in')).toBeInTheDocument()
  })

  it('should_fallBackToAGenericLabel_when_theSessionHasNoEmail', async () => {
    // given: a session row whose user object carries no email string
    await db.session.put({ key: SESSION_KEY, user: {}, accessToken: 'a', refreshToken: 'r' })

    // when
    renderPage()

    // then
    expect(await screen.findByText('Signed in')).toBeInTheDocument()
  })

  it('should_notFlashTheSignedOutState_when_theSessionReadHasNotResolved', () => {
    // given / when: useSession reports loading on the first render, before IndexedDB resolves
    renderPage()

    // then: asserted synchronously — the signed-out fallback must not appear during the load.
    // The loading state is now the Skeleton primitive (a `role="status"` live region, which a
    // bare `<p>` was not); the assertion below carrying this test's meaning is untouched.
    expect(screen.getByRole('status')).toHaveAccessibleName('Loading settings')
    expect(screen.queryByText('Not signed in')).not.toBeInTheDocument()
  })

  it('should_linkToThePlacesScreen_when_settingsLoads', async () => {
    // given / when
    renderPage()

    // then: the last raw-id control's screen is reachable from Settings — Task 12's own deploy
    // sentence depends on this route existing, not only on the page it points at
    await screen.findByText('lifter@example.com')
    expect(screen.getByRole('link', { name: 'Places' })).toHaveAttribute('href', '/settings/places')
  })

  it('should_linkToChangePassword_when_settingsLoads', async () => {
    renderPage()
    await screen.findByText('lifter@example.com')
    expect(screen.getByRole('link', { name: 'Change password' })).toHaveAttribute('href', '/settings/password')
  })

  it('should_linkToTheInstallPage_when_onAnIPhone', async () => {
    // given
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1')

    // when
    renderPage()

    // then
    await screen.findByText('lifter@example.com')
    expect(screen.getByRole('link', { name: 'Install on this phone' })).toHaveAttribute('href', '/settings/install')
  })

  it('should_leaveOutTheInstallPage_when_notOnIos', async () => {
    renderPage()
    await screen.findByText('lifter@example.com')
    expect(screen.queryByRole('link', { name: 'Install on this phone' })).not.toBeInTheDocument()
  })

  it('should_linkToTheAssistantsScreen_when_settingsLoads', async () => {
    renderPage()
    await screen.findByText('lifter@example.com')
    expect(screen.getByRole('link', { name: 'AI assistants' })).toHaveAttribute('href', '/settings/assistants')
  })

  it.each([
    ['Export and import', '/settings/export'],
    ['Your data and account', '/settings/data'],
    ['API tokens', '/settings/tokens'],
  ])('should_linkToInnerPage_%s', async (name, path) => {
    renderPage()
    await screen.findByText('lifter@example.com')
    expect(screen.getByRole('link', { name })).toHaveAttribute('href', path)
    expect(screen.queryByRole('button', { name: 'Download history' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Create token' })).not.toBeInTheDocument()
  })

  it('should_leadTheMoreRowsWithReminders_when_settingsLoads', async () => {
    // given / when
    renderPage()
    await screen.findByText('lifter@example.com')

    // then
    const first = screen.getByRole('heading', { name: 'More' }).nextElementSibling!.querySelector('a')
    expect(first).toHaveAccessibleName('Reminders')
    expect(first).toHaveAttribute('href', '/settings/reminders')
  })

  it('should_showTheScheduleOnTheRemindersRow_when_theReminderIsLoaded', async () => {
    // given: the Reminders page has been opened, so the account's reminder is in the cache
    const client = new QueryClient()
    client.setQueryData(REMINDERS_KEY, [
      { id: 'r1', daysOfWeek: [1, 3, 5], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: true },
    ])

    // when
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <SettingsPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // then
    expect(await screen.findByRole('link', { name: 'Reminders' })).toHaveAccessibleDescription('Mon · Wed · Fri at 18:00')
  })

  it('should_sayOffOnTheRemindersRow_when_theReminderIsSwitchedOff', async () => {
    // given
    const client = new QueryClient()
    client.setQueryData(REMINDERS_KEY, [
      { id: 'r1', daysOfWeek: [1], timeOfDay: '18:00', timeZone: 'Europe/Istanbul', enabled: false },
    ])

    // when
    render(
      <QueryClientProvider client={client}>
        <MemoryRouter>
          <SettingsPage />
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // then
    expect(await screen.findByRole('link', { name: 'Reminders' })).toHaveAccessibleDescription('Off')
  })
})

describe('SettingsPage sync status', () => {
  it('should_showWhenTheDeviceLastSynced_when_aPullHasSucceeded', async () => {
    // given
    await db.meta.put({ key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0 })

    // when
    renderPage()

    // then: the exact instant, formatted the way the component formats it, so the assertion
    // pins which field was read while staying locale- and timezone-independent.
    const expected = new Date(PULLED_AT).toLocaleString()
    expect(await screen.findByTestId('last-synced')).toHaveTextContent(expected)
  })

  it('should_notFlashNeverSynced_when_theMetaReadHasNotResolvedOnASyncedDevice', async () => {
    // given: a device that HAS synced before, with the meta read held pending. The session read
    // resolves normally, so the page reaches the state — session known, meta not — that produced
    // the flash. Both states are stable while meta stays held, so there is no race to lose.
    await db.meta.put({ key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0 })
    let releaseMeta = () => {}
    const held = new Promise<void>((resolve) => {
      releaseMeta = resolve
    })
    const realGet = db.meta.get.bind(db.meta)
    vi.spyOn(db.meta, 'get').mockImplementation(
      ((key: string) => held.then(() => realGet(key))) as typeof db.meta.get,
    )

    // when: let the session read resolve and paint while meta stays held
    renderPage()
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 50))
    })

    // then: while the meta read is pending the page must not claim the device has never synced
    expect(screen.queryByText(/Never/)).not.toBeInTheDocument()

    // and once it resolves, the real instant appears
    releaseMeta()
    expect(await screen.findByTestId('last-synced')).toHaveTextContent(new Date(PULLED_AT).toLocaleString())
  })

  it('should_sayItHasNeverSynced_when_noPullHasSucceeded', async () => {
    // given / when
    renderPage()

    // then
    expect(await screen.findByTestId('last-synced')).toHaveTextContent('Never')
  })

  it('should_showTheFailureReason_when_theLastSyncFailed', async () => {
    // given
    await db.meta.put({
      key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0,
      lastSyncFailedAt: FAILED_AT, lastSyncError: 'Failed to fetch',
    })

    // when
    renderPage()

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Failed to fetch')
  })

  it('should_showWhenTheLastSyncFailed_when_theLastSyncFailed', async () => {
    // given
    await db.meta.put({
      key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0,
      lastSyncFailedAt: FAILED_AT, lastSyncError: 'Failed to fetch',
    })

    // when
    renderPage()

    // then: the failure instant is rendered too, formatted the same way as the last-synced instant.
    const expected = new Date(FAILED_AT).toLocaleString()
    expect(await screen.findByTestId('last-sync-failed')).toHaveTextContent(expected)
  })

  it('should_showNoFailure_when_theLastSyncSucceeded', async () => {
    // given
    await db.meta.put({ key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0 })

    // when
    renderPage()

    // then
    await screen.findByTestId('last-synced')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_truncateTheError_when_theServerInfluencedErrorIsVeryLong', async () => {
    // given: lastSyncError is a server-influenced string with no length bound
    const longError = 'x'.repeat(MAX_SYNC_ERROR_LENGTH * 10)
    await db.meta.put({
      key: SYNC_META_KEY, cursor: 'c', lastPulledAt: PULLED_AT, serverTimeOffsetMs: 0,
      lastSyncFailedAt: FAILED_AT, lastSyncError: longError,
    })

    // when
    renderPage()

    // then: the bounded prefix renders, the string one character past the bound does not
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('x'.repeat(MAX_SYNC_ERROR_LENGTH))
    expect(alert).not.toHaveTextContent('x'.repeat(MAX_SYNC_ERROR_LENGTH + 1))
  })
})

describe('SettingsPage appearance and logging', () => {
  // Spec §7 admits this screen into the phase for exactly one reason: without a way to reach them
  // by hand, the colour-profile picker and the effort switch would be unverifiable. Each section
  // has its own isolated tests (AppearanceSection.test.tsx, LoggingSection.test.tsx); nothing
  // before this asserted that either actually reaches the Settings screen itself.
  it('should_reachTheColourProfilePicker_when_thePageMounts', async () => {
    // given / when
    renderPage()

    // then
    expect(
      await screen.findByRole('radiogroup', { name: /colour profile/i }),
    ).toBeInTheDocument()
  })

  it('should_reachTheEffortSwitch_when_thePageMounts', async () => {
    // given / when
    renderPage()

    // then
    expect(await screen.findByRole('switch', { name: /effort/i })).toBeInTheDocument()
  })
})

describe('SettingsPage sign out', () => {
  it('should_offerSignOut_when_thePageRenders', async () => {
    // given / when: the sign-out control is wired into the page. Its own behaviour is covered by
    // SignOutControl.test.tsx — this only pins that the page mounts it.
    renderPage()

    // then
    expect(await screen.findByRole('button', { name: 'Sign out' })).toBeInTheDocument()
  })
})


it('should_announceCachedCountsWithoutFetching_when_settingsLoads', async () => {
  const { api } = await import('../api/instance')
  const request = vi.spyOn(api, 'request').mockResolvedValue([])
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  client.setQueryData(['api-tokens'], [{ id: 'token' }])
  client.setQueryData(['oauth-grants'], [{ id: 'grant' }, { id: 'other' }])
  render(<QueryClientProvider client={client}><MemoryRouter><SettingsPage /></MemoryRouter></QueryClientProvider>)
  await screen.findByText('lifter@example.com')
  expect(screen.getByRole('link', { name: 'API tokens' })).toHaveAccessibleDescription('1 active')
  expect(screen.getByRole('link', { name: 'AI assistants' })).toHaveAccessibleDescription('2 connected')
  expect(request.mock.calls.filter(([path]) => path === '/api-tokens' || path === '/oauth/grants')).toHaveLength(0)
})

it('should_omitCountsWhenUncachedAndDescribeTheRows_when_settingsLoads', async () => {
  renderPage()
  await screen.findByText('lifter@example.com')
  expect(screen.getByRole('link', { name: 'Places' })).toHaveAccessibleDescription('Where you train · racks and plates')
  expect(screen.queryByText(/0 (active|connected)/)).not.toBeInTheDocument()
})

it('should_makeNoTokenOrGrantRequests_when_rootCaptionsAreUncached', async () => {
  const { api } = await import('../api/instance')
  const request = vi.spyOn(api, 'request').mockResolvedValue([])
  renderPage()
  await screen.findByText('lifter@example.com')
  expect(request.mock.calls.filter(([path]) => path === '/api-tokens' || path === '/oauth/grants')).toHaveLength(0)
})

describe('SettingsPage invites row', () => {
  const asRole = (role?: string) => db.session.put({
    key: SESSION_KEY,
    user: { email: 'lifter@example.com', role },
    accessToken: 'a',
    refreshToken: 'r',
  })

  it('should_hideTheInvitesRow_when_theUserIsNotAnAdministrator', async () => {
    // given
    await asRole('USER')

    // when
    renderPage()

    // then
    await screen.findByText('lifter@example.com')
    expect(screen.queryByRole('link', { name: 'Invites' })).not.toBeInTheDocument()
  })

  it('should_hideTheInvitesRow_when_theSessionCarriesNoRole', async () => {
    // given / when
    renderPage()

    // then
    await screen.findByText('lifter@example.com')
    expect(screen.queryByRole('link', { name: 'Invites' })).not.toBeInTheDocument()
  })

  it('should_linkToInvitesWithTheCachedPendingCount_when_theUserIsAnAdministrator', async () => {
    // given: one pending, one accepted, one expired
    await asRole('ADMIN')
    const future = new Date(Date.now() + 86_400_000).toISOString()
    const past = new Date(Date.now() - 86_400_000).toISOString()
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    client.setQueryData(['invites'], [
      { id: 'a', expiresAt: future },
      { id: 'b', expiresAt: future, acceptedAt: past },
      { id: 'c', expiresAt: past },
    ])

    // when
    render(<QueryClientProvider client={client}><MemoryRouter><SettingsPage /></MemoryRouter></QueryClientProvider>)

    // then
    await screen.findByText('lifter@example.com')
    const link = screen.getByRole('link', { name: 'Invites' })
    expect(link).toHaveAttribute('href', '/settings/invites')
    expect(link).toHaveAccessibleDescription('1 pending')
  })
})
