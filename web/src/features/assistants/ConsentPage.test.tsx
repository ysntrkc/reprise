import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { ProblemError } from '../../api/problem'
import ConsentPage from './ConsentPage'
import * as api from './api'
import * as link from './consentLink'
import { signOut } from '../../db/tokens'
import { unsubscribeThisDevice } from '../reminder/subscribe'
import { api as httpApi } from '../../api/instance'

vi.mock('../reminder/subscribe', () => ({ unsubscribeThisDevice: vi.fn().mockResolvedValue(undefined) }))

import { db } from '../../db/schema'

vi.mock('../../db/tokens', async (original) => ({
  ...(await original<typeof import('../../db/tokens')>()),
  signOut: vi.fn().mockResolvedValue(undefined),
}))

vi.mock('./api', async (original) => ({
  ...(await original<typeof import('./api')>()),
  getAuthorizationRequest: vi.fn(),
  approveAuthorizationRequest: vi.fn(),
  denyAuthorizationRequest: vi.fn(),
}))
vi.mock('./consentLink', async (original) => ({
  ...(await original<typeof import('./consentLink')>()),
  leaveTo: vi.fn(),
}))
vi.mock('../auth/hooks/useSession', () => ({
  useSession: () => ({ user: { email: 'me@example.com' }, loading: false }),
}))

const ID = 'A'.repeat(22)
const REQUEST = {
  clientName: 'ChatGPT',
  clientHost: 'chatgpt.com',
  redirectHost: 'chatgpt.com',
  loopback: false,
  requestedScopes: ['sessions:read', 'sessions:write', 'exercises:read'],
  unavailableScopes: ['symptoms'],
  expiresAt: '2026-10-01T12:00:00Z',
}

function renderPage() {
  render(
    <MemoryRouter initialEntries={[`/oauth/consent?request=${ID}`]}>
      <ConsentPage />
    </MemoryRouter>,
  )
}

beforeEach(() => {
  vi.spyOn(db.outbox, 'count').mockResolvedValue(0)
  vi.spyOn(db.deadLetters, 'count').mockResolvedValue(0)
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  window.dispatchEvent(new Event('online'))
  vi.mocked(api.getAuthorizationRequest).mockResolvedValue(REQUEST)
})
afterEach(() => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  vi.clearAllMocks()
})

describe('ConsentPage', () => {
  it('should_showWhoAsksAndWho_when_loaded', async () => {
    renderPage()
    expect(await screen.findByRole('heading', { name: 'ChatGPT wants to use your Reprise account' })).toBeInTheDocument()
    expect(screen.getByText('chatgpt.com')).toBeInTheDocument()
    expect(screen.getByText('Signed in as me@example.com')).toBeInTheDocument()
    expect(api.getAuthorizationRequest).toHaveBeenCalledWith(expect.anything(), ID)
  })

  it('should_precheckReadAndLeaveWriteUnchecked_when_loaded', async () => {
    renderPage()
    await screen.findByRole('heading')
    expect(screen.getByRole('checkbox', { name: /sessions:read|Sessions.*read/i })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: /exercises.*read/i })).toBeChecked()
    expect(screen.getByRole('checkbox', { name: /sessions.*write/i })).not.toBeChecked()
    expect(screen.getByText(/assistant-write switch/)).toBeInTheDocument()
    expect(screen.getByText('Not offered: symptoms')).toBeInTheDocument()
  })

  it('should_warn_when_theRequestIsLoopback', async () => {
    vi.mocked(api.getAuthorizationRequest).mockResolvedValue({ ...REQUEST, clientName: 'Claude Code', loopback: true })
    renderPage()
    expect(await screen.findByText('An app on this computer (Claude Code) will receive access')).toBeInTheDocument()
  })

  it('should_approveCheckedScopesAndLeave_when_approving', async () => {
    vi.mocked(api.approveAuthorizationRequest).mockResolvedValue('https://chatgpt.com/cb?code=1')
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('checkbox', { name: /sessions.*write/i }))
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }))
    await waitFor(() => expect(link.leaveTo).toHaveBeenCalledWith('https://chatgpt.com/cb?code=1'))
    expect(api.approveAuthorizationRequest).toHaveBeenCalledWith(
      expect.anything(), ID, ['sessions:read', 'sessions:write', 'exercises:read'],
    )
  })

  it('should_disableApprove_when_nothingIsChecked', async () => {
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('checkbox', { name: /sessions.*read/i }))
    await userEvent.click(screen.getByRole('checkbox', { name: /exercises.*read/i }))
    expect(screen.getByRole('button', { name: 'Approve' })).toBeDisabled()
  })

  it('should_leaveWithTheDenyRedirect_when_denying', async () => {
    vi.mocked(api.denyAuthorizationRequest).mockResolvedValue('https://chatgpt.com/cb?error=access_denied')
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('button', { name: 'Deny' }))
    await waitFor(() => expect(link.leaveTo).toHaveBeenCalledWith('https://chatgpt.com/cb?error=access_denied'))
  })

  it('should_showExpired_when_theRequestIs404', async () => {
    vi.mocked(api.getAuthorizationRequest).mockRejectedValue(
      new ProblemError({ status: 404, title: 'Not Found', detail: '', errors: [] }),
    )
    renderPage()
    expect(await screen.findByText('This sign-in request has expired. Start again from your assistant.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument()
  })

  it('should_showExpired_when_noRequestIdIsGiven', async () => {
    render(<MemoryRouter initialEntries={['/oauth/consent']}><ConsentPage /></MemoryRouter>)
    expect(await screen.findByText('This sign-in request has expired. Start again from your assistant.')).toBeInTheDocument()
    expect(api.getAuthorizationRequest).not.toHaveBeenCalled()
  })

  it('should_showAlert_when_approveFails', async () => {
    vi.mocked(api.approveAuthorizationRequest).mockRejectedValue(new Error('boom'))
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('boom')
    expect(link.leaveTo).not.toHaveBeenCalled()
  })

  it('should_showConnectionMessageAndNoButtons_when_offline', async () => {
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    window.dispatchEvent(new Event('offline'))
    renderPage()
    expect(await screen.findByText('Connecting an assistant needs a connection.')).toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
  })

  it('should_showExpired_when_approveIs404', async () => {
    vi.mocked(api.approveAuthorizationRequest).mockRejectedValue(
      new ProblemError({ status: 404, title: 'Not Found', detail: 'gone', errors: [] }),
    )
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('button', { name: 'Approve' }))
    expect(await screen.findByText('This sign-in request has expired. Start again from your assistant.')).toBeInTheDocument()
    expect(screen.queryByText('gone')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument()
  })

  it('should_showExpired_when_denyIs404', async () => {
    vi.mocked(api.denyAuthorizationRequest).mockRejectedValue(
      new ProblemError({ status: 404, title: 'Not Found', detail: 'gone', errors: [] }),
    )
    renderPage()
    await screen.findByRole('heading')
    await userEvent.click(screen.getByRole('button', { name: 'Deny' }))
    expect(await screen.findByText('This sign-in request has expired. Start again from your assistant.')).toBeInTheDocument()
  })

  it('should_sendOnce_when_approveIsClickedTwiceWhilePending', async () => {
    let resolve: (to: string) => void = () => {}
    vi.mocked(api.approveAuthorizationRequest).mockReturnValue(new Promise<string>((r) => { resolve = r }))
    renderPage()
    await screen.findByRole('heading')
    const approve = screen.getByRole('button', { name: 'Approve' })
    await userEvent.click(approve)
    await userEvent.click(approve)
    expect(api.approveAuthorizationRequest).toHaveBeenCalledTimes(1)
    resolve('https://chatgpt.com/cb?code=1')
    await waitFor(() => expect(link.leaveTo).toHaveBeenCalledTimes(1))
  })

  it('should_showAlert_when_loadFailsWithAnotherError', async () => {
    vi.mocked(api.getAuthorizationRequest).mockRejectedValue(new Error('server exploded'))
    renderPage()
    expect(await screen.findByRole('alert')).toHaveTextContent('server exploded')
    expect(screen.queryByRole('button', { name: 'Approve' })).not.toBeInTheDocument()
  })

  it('should_showWhereTheCodeGoes_when_loaded', async () => {
    vi.mocked(api.getAuthorizationRequest).mockResolvedValue({ ...REQUEST, redirectHost: 'callback.example.org' })
    renderPage()
    expect(await screen.findByText("You'll return to callback.example.org.")).toBeInTheDocument()
  })

  it('should_signOutAndGoToLoginWithRequest_when_notYouIsClicked', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter initialEntries={[`/oauth/consent?request=${ID}`]}>
        <Routes>
          <Route path="/oauth/consent" element={<ConsentPage />} />
          <Route path="/login" element={<Where />} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByRole('heading')
    expect(screen.getByText(/show as expired/)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Not you? Sign out' }))
    expect(await screen.findByText(`/login?consent=${ID}`)).toBeInTheDocument()
    expect(unsubscribeThisDevice).toHaveBeenCalledWith(httpApi)
    expect(vi.mocked(unsubscribeThisDevice).mock.invocationCallOrder[0]).toBeLessThan(vi.mocked(signOut).mock.invocationCallOrder[0]!)
    expect(signOut).toHaveBeenCalledWith(db)
  })

  it('should_notSignOut_when_unsentChangesExist', async () => {
    vi.spyOn(db.outbox, 'count').mockResolvedValue(2)
    const user = userEvent.setup()
    renderPage()
    await screen.findByRole('heading')
    await user.click(screen.getByRole('button', { name: 'Not you? Sign out' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(/unsent changes/)
    expect(signOut).not.toHaveBeenCalled()
  })
})

function Where() {
  const location = useLocation()
  return <p>{location.pathname + location.search}</p>
}

it('should_putDenyAnd56pxApproveInTheFooter_when_ready', async () => {
  renderPage()
  const approve = await screen.findByRole('button', { name: 'Approve' })
  expect(approve).toHaveClass('min-h-14')
  expect(approve.closest('footer')).not.toBeNull()
  expect(screen.getByRole('button', { name: 'Deny' })).toHaveAttribute('data-variant', 'secondary')
})
