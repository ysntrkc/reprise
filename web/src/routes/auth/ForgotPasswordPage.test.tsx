import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ProblemError, parseProblem } from '../../api/problem'
import ForgotPasswordPage from './ForgotPasswordPage'

const { publicRequest } = vi.hoisted(() => ({ publicRequest: vi.fn() }))
vi.mock('../../api/instance', () => ({ api: { publicRequest } }))
const email = 'sam@example.com'
const confirmation = 'If an account uses this email, we’ll send a reset link. Check your inbox, and the spam folder. The link works once.'
function open(search = '', state: unknown = { email }) {
  render(<MemoryRouter initialEntries={[{ pathname: '/forgot-password', search, state }]}><ForgotPasswordPage /></MemoryRouter>)
}
function submit() { fireEvent.click(screen.getByRole('button', { name: 'Send reset link' })) }
beforeEach(() => { publicRequest.mockReset().mockResolvedValue(undefined) })
afterEach(() => vi.useRealTimers())

describe('ForgotPasswordPage', () => {
  it('should_prefillEmail_when_routerStateCarriesIt', () => {
    // Given / When
    open()
    // Then
    expect(screen.getByLabelText('Email')).toHaveValue(email)
    expect(screen.getByLabelText('Email')).toHaveAttribute('autocomplete', 'username')
  })
  it('should_showNeutralConfirmation_when_204', async () => {
    // Given
    open()
    // When
    submit()
    // Then
    expect(await screen.findByRole('status')).toHaveTextContent(confirmation)
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveClass('bg-accent-bg')
    expect(screen.getByRole('button', { name: 'Send again' })).not.toHaveClass('bg-accent-bg')
  })
  it('should_notShowConfirmation_when_networkFails', async () => {
    // Given
    publicRequest.mockRejectedValue(new TypeError('Failed to fetch'))
    open()
    // When
    submit()
    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not connect. Check your connection and try again.')
    expect(screen.queryByText(confirmation)).not.toBeInTheDocument()
    // Focus moves in an effect, which React runs in a later task than the commit that shows the alert.
    await waitFor(() => expect(screen.getByRole('alert')).toHaveFocus())
  })
  it('should_resendSameEmail_when_sendAgain', async () => {
    // Given
    open()
    submit()
    await screen.findByRole('status')
    // When
    fireEvent.click(screen.getByRole('button', { name: 'Send again' }))
    // Then
    await waitFor(() => expect(publicRequest).toHaveBeenCalledTimes(2))
    for (const call of publicRequest.mock.calls) expect(call).toEqual(['/auth/password/forgot', { method: 'POST', body: JSON.stringify({ email }) }])
  })
  it('should_countDown_when_429', async () => {
    // Given
    vi.useFakeTimers()
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(429, { retryAfterSeconds: 3 })))
    open()
    // When
    await act(async () => { submit(); await Promise.resolve() })
    // Then
    expect(screen.getByText('0:03')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Send reset link' })).toBeDisabled()
    await act(() => vi.advanceTimersByTimeAsync(3000))
    expect(screen.getByRole('button', { name: 'Send reset link' })).toBeEnabled()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
  it('should_carryReturnQuery_when_goingBackToSignIn', async () => {
    // Given
    const query = '?consent=' + 'a'.repeat(22)
    open(query)
    // When
    submit()
    await screen.findByRole('status')
    // Then
    expect(screen.getByRole('link', { name: 'Sign in' })).toHaveAttribute('href', '/login' + query)
    expect(screen.getByRole('link', { name: 'Back to sign in' })).toHaveAttribute('href', '/login' + query)
  })
})
