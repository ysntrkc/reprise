import { StrictMode } from 'react'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Dexie from 'dexie'
import { ProblemError, parseProblem } from '../../api/problem'
import { db, SESSION_KEY, SYNC_META_KEY } from '../../db/schema'
import { clearPasswordChanged, markPasswordChanged, peekPasswordChanged } from '../../features/auth/passwordChanged'
import App from '../../App'
import ResetTokenScope from '../../features/auth/ResetTokenScope'
import LoginPage from './LoginPage'
import ResetPasswordPage from './ResetPasswordPage'

const { publicRequest } = vi.hoisted(() => ({ publicRequest: vi.fn() }))
vi.mock('../../api/instance', () => ({ api: { publicRequest } }))
vi.mock('../../features/sync/useSyncLoop', () => ({ useSyncLoop: vi.fn() }))
vi.mock('../../components/ConflictBanner', () => ({ default: () => null }))
vi.mock('../../components/DeadLetterNotice', () => ({ default: () => null }))
vi.mock('../../components/OfflineIndicator', () => ({ default: () => null }))
vi.mock('../../features/account/PendingDeletionBanner', () => ({ default: () => null }))
vi.mock('../../features/units/UnitProvider', () => ({ default: ({ children }: { children: React.ReactNode }) => children }))
vi.mock('../RoutinesPage', () => ({ default: () => <h1>Today</h1> }))
const password = 'new-password-123'
function Location() {
  const location = useLocation()
  const { pathname, search } = location
  const state: unknown = location.state
  return <div data-testid="location">{JSON.stringify({ pathname, search, state })}</div>
}
function Pages() {
  return <><Location /><Routes>
    <Route path="/reset-password" element={<ResetPasswordPage />} />
    <Route path="/login" element={<LoginPage />} />
  </Routes></>
}
function readLocation() {
  return JSON.parse(screen.getByTestId('location').textContent) as { pathname: string; search: string; state: unknown }
}
function open(token = 'abc', strict = false) {
  const tree = <MemoryRouter initialEntries={[{ pathname: '/reset-password', search: token ? '?token=' + token : '', state: { keep: 'router state' } }]}><ResetTokenScope><Pages /></ResetTokenScope></MemoryRouter>
  return render(strict ? <StrictMode>{tree}</StrictMode> : tree)
}
function submit() {
  fireEvent.change(screen.getByLabelText('New password'), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Set new password' }))
}
function expectResetCalls(count = 1) {
  expect(publicRequest).toHaveBeenCalledTimes(count)
  expect(publicRequest).toHaveBeenLastCalledWith('/auth/password/reset', { method: 'POST', body: JSON.stringify({ token: 'abc', newPassword: password }) })
}
async function seedSession() {
  await db.session.put({ key: SESSION_KEY, user: { id: 'u1' }, accessToken: 'old-a', refreshToken: 'old-r' })
  await db.outbox.put({ entityType: 'ROUTINE', entityId: 'r1', operation: 'UPSERT', baseVersion: null, clientUpdatedAt: '2026-10-16T00:00:00Z', queuedAt: '2026-10-16T00:00:00Z', payload: { name: 'Unsent' } })
  await db.meta.put({ key: SYNC_META_KEY, lastUserId: 'u1', cursor: null, lastPulledAt: null, serverTimeOffsetMs: 0 })
}
beforeEach(async () => {
  clearPasswordChanged()
  publicRequest.mockReset().mockResolvedValue(undefined)
  sessionStorage.clear()
  await db.session.clear()
  await db.outbox.clear()
  await db.meta.clear()
})

describe('ResetPasswordPage', () => {
  it('should_scrubTokenFromUrlAndStillSendIt', async () => {
    // Given / When
    open()
    // Then
    expect(readLocation().search).toBe('')
    expect(readLocation().state).toEqual({ keep: 'router state' })
    submit()
    await waitFor(() => expectResetCalls())
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
  })
  it('should_keepTokenAcrossStrictModeRemount', async () => {
    // Given
    open('abc', true)
    // When
    submit()
    // Then
    await waitFor(() => expectResetCalls())
  })
  it('should_showDeadState_when_tokenMissing', () => {
    // Given / When
    open('')
    // Then
    expect(screen.getByRole('heading', { name: 'This link can’t be used' })).toBeInTheDocument()
    expect(screen.getByText('It is invalid, has expired, or was already used. Ask for a new one.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Send a new link' })).toHaveAttribute('href', '/forgot-password')
    expect(publicRequest).not.toHaveBeenCalled()
  })
  it('should_showDeadState_when_401', async () => {
    // Given
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(401, {})))
    open()
    // When
    submit()
    // Then
    // Focus moves in an effect, which can run after findBy has already resumed the test.
    const heading = await screen.findByRole('heading', { name: 'This link can’t be used' })
    await waitFor(() => expect(heading).toHaveFocus())
    expect(screen.queryByLabelText('New password')).not.toBeInTheDocument()
  })
  it('should_keepTokenAndShowSuffix_when_networkFails', async () => {
    // Given
    publicRequest.mockRejectedValue(new TypeError('Failed to fetch'))
    open()
    // When
    submit()
    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not connect. Check your connection and try again. Your link still works.')
    await waitFor(() => expect(screen.getByRole('alert')).toHaveFocus())
    await waitFor(() => expect(screen.getByRole('button', { name: 'Set new password' })).toBeEnabled())
    submit()
    await waitFor(() => expectResetCalls(2))
  })
  it('should_sendOnce_when_submittedTwiceQuickly', async () => {
    // Given
    let resolve!: () => void
    publicRequest.mockReturnValue(new Promise<void>((done) => { resolve = done }))
    open()
    // When
    const input = screen.getByLabelText('New password')
    fireEvent.change(input, { target: { value: password } })
    const form = input.closest('form')!
    fireEvent.submit(form)
    fireEvent.submit(form)
    // Then
    await waitFor(() => expectResetCalls())
    expect(screen.getByRole('button', { name: 'Set new password' })).toBeDisabled()
    await act(async () => { resolve(); await Promise.resolve() })
    expectResetCalls()
  })
  it('should_warnAboutTokensAndAssistants_beforeSubmit', () => {
    // Given / When
    open()
    // Then
    expect(screen.getByText('This signs you out everywhere and disconnects your API tokens and AI assistants.')).toBeInTheDocument()
    expect(screen.getByLabelText('New password')).toHaveAttribute('autocomplete', 'new-password')
    expect(screen.getByText('At least 12 characters. No other rules.')).toBeInTheDocument()
  })
  it('should_showSignedInNotice_when_userSignedIn', async () => {
    // Given
    await seedSession()
    open()
    // When / Then
    expect(await screen.findByText('You’re signed in on this phone. It will be signed out too. Sets that haven’t synced stay here and send once you sign in again.')).toBeInTheDocument()
  })
  it('should_endOnlyLocalSessionAndFlag_when_signedInResetSucceeds', async () => {
    // Given
    await seedSession()
    // Hold the delete after it takes effect to prove the flag precedes the identity change.
    const clear = db.session.delete.bind(db.session)
    let release!: () => void
    const gate = new Promise<void>((resolve) => { release = resolve })
    const deletion = vi.spyOn(db.session, 'delete').mockImplementation((key) => {
      expect(peekPasswordChanged()).toBe(true)
      return clear(key).then(() => gate)
    })
    open()
    // When
    submit()
    // Then
    try {
      await waitFor(() => expect(deletion).toHaveBeenCalledWith(SESSION_KEY))
      expect(await db.session.get(SESSION_KEY)).toBeUndefined()
      expect(await db.outbox.count()).toBe(1)
      expect((await db.meta.get(SYNC_META_KEY))?.lastUserId).toBe('u1')
    } finally {
      await act(async () => { release(); await Promise.resolve() })
      deletion.mockRestore()
    }
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
  })
  it('should_redirectToLogin_when_flagPendingOnMount', async () => {
    // Given
    markPasswordChanged()
    // When
    open('')
    // Then
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
    expect(readLocation().pathname).toBe('/login')
    expect(publicRequest).not.toHaveBeenCalled()
  })
  it('should_notRenderNavigateToLogin_beforeSessionRowIsGone_whenSignedInResetSucceeds', async () => {
    // Given
    await seedSession()
    let release!: () => void
    const gate = new Promise<void>((resolve) => { release = resolve })
    const clear = db.session.delete.bind(db.session)
    const deletion = vi.spyOn(db.session, 'delete').mockImplementation((key) => {
      return Dexie.Promise.resolve(gate).then(() => clear(key))
    })
    const { rerender } = open()
    // When
    submit()
    await waitFor(() => expect(deletion).toHaveBeenCalledWith(SESSION_KEY))
    expect(await db.session.get(SESSION_KEY)).toBeDefined()
    rerender(<MemoryRouter initialEntries={[{ pathname: '/reset-password', search: '', state: { keep: 'router state' } }]}><ResetTokenScope><Pages /></ResetTokenScope></MemoryRouter>)
    // Then
    try {
      expect(readLocation().pathname).toBe('/reset-password')
    } finally {
      release()
      deletion.mockRestore()
    }
    await waitFor(() => expect(readLocation().pathname).toBe('/login'))
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
  })
  it('should_keepSuccessNotice_when_identityChangeRemountsTree', async () => {
    // Given
    await seedSession()
    window.history.replaceState(null, '', '/reset-password?token=abc')
    render(<StrictMode><App /></StrictMode>)
    await screen.findByText(/You’re signed in on this phone/)
    expect(window.location.search).toBe('')
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument()
    // When
    submit()
    // Then
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
    expect(await db.session.get(SESSION_KEY)).toBeUndefined()
    expect(await db.outbox.count()).toBe(1)
    expect((await db.meta.get(SYNC_META_KEY))?.lastUserId).toBe('u1')
    await waitFor(() => expect(window.location.pathname).toBe('/login'))
  })
})
