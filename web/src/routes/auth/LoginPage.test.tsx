import { StrictMode } from 'react'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ProblemError, parseProblem } from '../../api/problem'
import { markPasswordChanged, peekPasswordChanged } from '../../features/auth/passwordChanged'
import LoginPage from './LoginPage'
import ForgotPasswordPage from './ForgotPasswordPage'

const { publicRequest } = vi.hoisted(() => ({ publicRequest: vi.fn() }))
vi.mock('../../api/instance', () => ({ api: { publicRequest } }))
const share = 'a'.repeat(43)

function Destination() {
  const location = useLocation()
  const state: unknown = location.state
  return <output>{JSON.stringify({ url: location.pathname + location.search, state })}</output>
}

function open(search = '') {
  render(<StrictMode><MemoryRouter initialEntries={['/login' + search]}><Routes>
    <Route path="/login" element={<LoginPage />} />
    <Route path="/forgot-password" element={<Destination />} />
  </Routes></MemoryRouter></StrictMode>)
}

function submit() {
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'short' } })
  fireEvent.click(screen.getByRole('button', { name: 'Sign in' }))
}

beforeEach(() => {
  publicRequest.mockReset().mockRejectedValue(new TypeError('Failed to fetch'))
  sessionStorage.clear()
})
afterEach(() => vi.useRealTimers())

describe('LoginPage', () => {
  it('should_showServerMessage_when_credentialsRejected', async () => {
    // Given
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(401, { detail: 'Email or password is incorrect' })))
    open()
    // When
    submit()
    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Email or password is incorrect')
    await waitFor(() => expect(screen.getByRole('alert')).toHaveFocus())
  })

  it('should_disableSubmitAndCountDown_when_rateLimited', async () => {
    // Given
    vi.useFakeTimers()
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(429, { retryAfterSeconds: 272 })))
    open()
    // When
    await act(async () => {
      submit()
      await Promise.resolve()
    })
    // Then
    expect(screen.getByText('4:32')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeDisabled()
    await act(() => vi.advanceTimersByTimeAsync(272_000))
    expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_showConnectionLine_when_fetchRejects', async () => {
    // Given
    open()
    // When
    submit()
    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not connect. Check your connection and try again.')
  })

  it('should_submitAutofilledValues_when_noInputEventsFired', async () => {
    // Given
    open()
    // When: change only, with no input or blur event; login accepts short existing passwords.
    submit()
    // Then
    await waitFor(() => expect(publicRequest).toHaveBeenCalledWith('/auth/login', {
      method: 'POST', body: JSON.stringify({ email: 'sam@example.com', password: 'short' }),
    }))
    expect(screen.getByLabelText('Email')).toHaveAttribute('autocomplete', 'username')
    expect(screen.getByLabelText('Password')).toHaveAttribute('autocomplete', 'current-password')
  })

  it('should_showPasswordChangedOnce_when_flagSet', () => {
    // Given
    markPasswordChanged()
    // When
    open()
    // Then
    expect(screen.getByRole('status')).toHaveTextContent('Password changed. Sign in with your new password.')
    expect(peekPasswordChanged()).toBe(false)
  })

  it('should_carryReturnQuery_when_linkingToRegisterAndForgot', () => {
    // Given / When
    open('?share=' + share)
    // Then
    expect(screen.getByRole('link', { name: 'Create account' })).toHaveAttribute('href', '/register?share=' + share)
    expect(screen.getByRole('link', { name: 'Forgot password?' })).toHaveAttribute('href', '/forgot-password?share=' + share)
  })

  it('should_passEmailInRouterState_when_openingForgotPassword', () => {
    // Given
    open('?share=' + share)
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
    // When
    fireEvent.click(screen.getByRole('link', { name: 'Forgot password?' }))
    // Then
    const destination = JSON.parse(screen.getByRole('status').textContent) as { url: string; state: { email: string } }
    expect(destination.url).toBe('/forgot-password?share=' + share)
    expect(destination.url).not.toContain('@')
    expect(destination.state).toEqual({ email: 'sam@example.com' })
  })

  it('should_showShareCaption_when_shareReturnPresent', () => {
    // Given / When
    open('?share=' + share)
    // Then
    expect(screen.getByText('Sign in to add the shared routine. You’ll come back to it after.')).toBeInTheDocument()
  })

  it('should_sendOnce_when_submittedTwiceInSameTick', async () => {
    // Given
    let resolve!: () => void
    publicRequest.mockReturnValue(new Promise<void>((done) => { resolve = done }))
    open()
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'short' } })
    const form = screen.getByRole('button', { name: 'Sign in' }).closest('form')!
    // When: two submits in the same tick
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    // Then
    await waitFor(() => expect(publicRequest).toHaveBeenCalledTimes(1))
    await act(async () => { resolve(); await Promise.resolve() })
    // The handler still reads IndexedDB after the request settles. The button comes back only when
    // the handler has finished; ending sooner leaves its state update to land after teardown.
    await waitFor(() => expect(screen.getByRole('button', { name: 'Sign in' })).toBeEnabled())
    expect(publicRequest).toHaveBeenCalledTimes(1)
  })

  it('should_prefillForgotEmail_when_navigatingAfterChangeOnly', () => {
    // Given
    render(
      <StrictMode>
        <MemoryRouter initialEntries={['/login']}>
          <Routes>
            <Route path="/login" element={<LoginPage />} />
            <Route path="/forgot-password" element={<ForgotPasswordPage />} />
          </Routes>
        </MemoryRouter>
      </StrictMode>
    )
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
    // When
    fireEvent.click(screen.getByRole('link', { name: 'Forgot password?' }))
    // Then
    expect(screen.getByRole('heading', { name: 'Forgot password' })).toBeInTheDocument()
    expect(screen.getByLabelText('Email')).toHaveValue('sam@example.com')
  })
})
