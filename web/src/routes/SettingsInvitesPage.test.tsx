import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import 'fake-indexeddb/auto'
import { MemoryRouter, Route, Routes } from 'react-router'
import { ProblemError, parseProblem } from '../api/problem'
import { db, SESSION_KEY } from '../db/schema'
import SettingsInvitesPage from './SettingsInvitesPage'

const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('../api/instance', () => ({ api: { request } }))

const DAY = 24 * 60 * 60_000
const iso = (offsetDays: number) => new Date(Date.now() + offsetDays * DAY).toISOString()
const CODE = 'rpi_9f3a2c8e41b7d05c'

const pending = { id: 'p1', email: 'alex@example.com', createdAt: iso(-1), expiresAt: iso(6) }
const open = { id: 'p2', createdAt: iso(-2), expiresAt: iso(5) }
const accepted = { id: 'a1', email: 'jo@example.com', createdAt: iso(-9), expiresAt: iso(-2), acceptedAt: iso(-8) }
const expired = { id: 'e1', createdAt: iso(-20), expiresAt: iso(-13) }

function serve(list: unknown[]) {
  request.mockImplementation((path: string, init?: RequestInit) => {
    if (init?.method === 'POST') return Promise.resolve({ id: 'n1', code: CODE, email: 'friend@example.com', expiresAt: iso(7) })
    if (init?.method === 'DELETE') return Promise.resolve(undefined)
    if (path === '/invites') return Promise.resolve(list)
    throw new Error(`unexpected ${path}`)
  })
}

function renderPage() {
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter><SettingsInvitesPage /></MemoryRouter>
    </QueryClientProvider>,
  )
}

function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

const signIn = (role: string) => db.session.put({ key: SESSION_KEY, user: { email: 'sam@example.com', role }, accessToken: 'a', refreshToken: 'r' })

beforeEach(async () => {
  request.mockReset()
  setOnline(true)
  await db.session.clear()
  await signIn('ADMIN')
})
afterEach(() => { setOnline(true); vi.restoreAllMocks(); Reflect.deleteProperty(navigator, 'share') })

describe('SettingsInvitesPage', () => {
  it('should_showPendingAcceptedAndExpiredChipsAndRevokeOnlyOnPending_when_listed', async () => {
    // given
    serve([accepted, pending, expired, open])

    // when
    renderPage()

    // then
    const rows = await screen.findAllByRole('listitem')
    expect(rows).toHaveLength(4)
    const [first, second, third, fourth] = rows as [HTMLElement, HTMLElement, HTMLElement, HTMLElement]
    expect(within(first).getByText('alex@example.com')).toBeInTheDocument()
    expect(within(first).getByText('Pending')).toBeInTheDocument()
    expect(within(second).getByText('Anyone with the code')).toBeInTheDocument()
    expect(within(third).getByText('Accepted')).toBeInTheDocument()
    expect(within(fourth).getByText('Expired')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: /^Revoke/ })).toHaveLength(2)
    expect(within(third).queryByRole('button')).not.toBeInTheDocument()
    expect(within(fourth).queryByRole('button')).not.toBeInTheDocument()
  })

  it('should_showTheCodeOnceWithCopyAndShare_when_anInviteIsCreated', async () => {
    // given
    serve([])
    const share = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'share', { value: share, configurable: true })
    const user = userEvent.setup()
    const writeText = vi.spyOn(navigator.clipboard, 'writeText').mockResolvedValue(undefined)
    renderPage()
    await screen.findByText('No invites yet. Create one above to let someone in.')

    // when
    await user.type(screen.getByLabelText('Email (optional)'), 'friend@example.com')
    await user.click(screen.getByRole('button', { name: 'Create invite' }))

    // then: sent with the default 7 days, the code shown with its warning and the form gone
    expect(request).toHaveBeenCalledWith('/invites', { method: 'POST', body: JSON.stringify({ email: 'friend@example.com', expiresInDays: 7 }) })
    expect(await screen.findByText(CODE)).toBeInTheDocument()
    expect(screen.getByText(/Shown only now/)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Create invite' })).not.toBeInTheDocument()

    // and Copy and Share carry the code and the register link
    await user.click(screen.getByRole('button', { name: 'Copy code' }))
    expect(writeText).toHaveBeenCalledWith(CODE)
    expect(await screen.findByText('Copied.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Share link' }))
    expect(share).toHaveBeenCalledWith({ url: `${window.location.origin}/register#code=${CODE}` })

    // and it is gone once the form comes back
    await user.click(screen.getByRole('button', { name: 'Invite someone else' }))
    expect(screen.queryByText(CODE)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Create invite' })).toBeInTheDocument()
  })

  it('should_omitTheEmailAndSendTheChosenExpiry_when_theEmailIsEmpty', async () => {
    // given
    serve([])
    const user = userEvent.setup()
    renderPage()
    await screen.findByText('No invites yet. Create one above to let someone in.')

    // when
    await user.click(screen.getByRole('button', { name: '30 days' }))
    await user.click(screen.getByRole('button', { name: 'Create invite' }))

    // then
    expect(request).toHaveBeenCalledWith('/invites', { method: 'POST', body: JSON.stringify({ expiresInDays: 30 }) })
  })

  it('should_hideShare_when_theBrowserCannotShare', async () => {
    // given
    serve([])
    const user = userEvent.setup()
    renderPage()
    await screen.findByText('No invites yet. Create one above to let someone in.')

    // when
    await user.click(screen.getByRole('button', { name: 'Create invite' }))

    // then
    await screen.findByText(CODE)
    expect(screen.queryByRole('button', { name: 'Share link' })).not.toBeInTheDocument()
  })

  it('should_askBeforeRevokingThenDeleteAndReload_when_revokeIsConfirmed', async () => {
    // given
    serve([pending])
    const user = userEvent.setup()
    renderPage()

    // when
    await user.click(await screen.findByRole('button', { name: 'Revoke alex@example.com' }))
    expect(request).not.toHaveBeenCalledWith('/invites/p1', expect.anything())
    expect(screen.getByText('Revoke this invite? The code stops working at once.')).toBeInTheDocument()
    serve([])
    await user.click(screen.getByRole('button', { name: 'Confirm revoke alex@example.com' }))

    // then
    expect(request).toHaveBeenCalledWith('/invites/p1', { method: 'DELETE' })
    expect(await screen.findByText('No invites yet. Create one above to let someone in.')).toBeInTheDocument()
  })

  it('should_sayTheCodeStopsWorkingAtOnce_when_askingToRevoke', async () => {
    // given
    serve([pending])
    const user = userEvent.setup()
    renderPage()

    // when
    await user.click(await screen.findByRole('button', { name: 'Revoke alex@example.com' }))

    // then
    expect(screen.getByText('Revoke this invite? The code stops working at once.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Keep alex@example.com' })).toHaveAttribute('data-variant', 'ghost')
  })

  it('should_giveEachOpenInviteItsOwnRevokeName_when_severalHaveNoEmail', async () => {
    // given: two open invites with different expiry
    serve([open, { ...open, id: 'p3', expiresAt: iso(2) }])

    // when
    renderPage()

    // then
    const buttons = await screen.findAllByRole('button', { name: /^Revoke Anyone with the code, expires / })
    const names = buttons.map((button) => button.getAttribute('aria-label'))
    expect(new Set(names).size).toBe(2)
  })

  it('should_redirectToSettingsWithoutLoadingInvites_when_theUserIsNotAnAdministrator', async () => {
    // given
    await signIn('USER')
    serve([pending])

    // when
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter initialEntries={['/settings/invites']}>
          <Routes>
            <Route path="/settings" element={<h1>Settings home</h1>} />
            <Route path="/settings/invites" element={<SettingsInvitesPage />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    )

    // then
    expect(await screen.findByRole('heading', { name: 'Settings home' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Create invite' })).not.toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('should_keepTheInvite_when_revokeIsCancelled', async () => {
    // given
    serve([pending])
    const user = userEvent.setup()
    renderPage()
    await user.click(await screen.findByRole('button', { name: 'Revoke alex@example.com' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Keep alex@example.com' }))

    // then
    expect(screen.queryByText('Revoke this invite?')).not.toBeInTheDocument()
    expect(request).not.toHaveBeenCalledWith('/invites/p1', expect.anything())
  })

  it('should_showTheServersReason_when_createIsRefused', async () => {
    // given
    serve([])
    request.mockImplementation((_path: string, init?: RequestInit) => init?.method === 'POST'
      ? Promise.reject(new ProblemError(parseProblem(400, { status: 400, title: 'x', detail: 'Email must be valid' }, null)))
      : Promise.resolve([]))
    const user = userEvent.setup()
    renderPage()
    await screen.findByText('No invites yet. Create one above to let someone in.')

    // when
    await user.click(screen.getByRole('button', { name: 'Create invite' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Email must be valid')
    expect(screen.getByRole('button', { name: 'Create invite' })).toBeEnabled()
  })

  it('should_disableCreateAndExplain_when_offline', async () => {
    // given
    serve([])
    setOnline(false)

    // when
    renderPage()

    // then
    expect(await screen.findByRole('button', { name: 'Create invite' })).toBeDisabled()
    expect(screen.getByText('Invites need a connection.')).toBeInTheDocument()
    expect(screen.getByText('The invite list needs a connection.')).toBeInTheDocument()
    await waitFor(() => expect(request).not.toHaveBeenCalled())
  })
})
