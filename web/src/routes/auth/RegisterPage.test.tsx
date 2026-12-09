import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ProblemError, parseProblem } from '../../api/problem'
import RegisterPage from './RegisterPage'

const { publicRequest } = vi.hoisted(() => ({ publicRequest: vi.fn() }))
vi.mock('../../api/instance', () => ({ api: { publicRequest } }))

function open() {
  render(<MemoryRouter><RegisterPage /></MemoryRouter>)
}
function submit(password = 'twelve chars long') {
  fireEvent.change(screen.getByLabelText('Invite code'), { target: { value: 'rpi_invite' } })
  fireEvent.change(screen.getByLabelText('Display name'), { target: { value: 'Sam' } })
  fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: password } })
  fireEvent.click(screen.getByRole('button', { name: 'Create account' }))
}
beforeEach(() => {
  publicRequest.mockReset().mockRejectedValue(new TypeError('Failed to fetch'))
})

describe('RegisterPage', () => {
  it('should_orderFieldsInviteNameEmailPassword', () => {
    // Given / When
    const { container } = render(<MemoryRouter><RegisterPage /></MemoryRouter>)
    // Then
    expect(Array.from(container.querySelectorAll('label'), (label) => label.textContent)).toEqual(['Invite code', 'Display name', 'Email', 'Password'])
  })

  it('should_focusPasswordWithCount_when_tooShort', async () => {
    // Given
    open()
    // When
    submit('12345678901')
    // Then
    expect(await screen.findByText('Use at least 12 characters. This one has 11.')).toBeInTheDocument()
    await waitFor(() => expect(screen.getByLabelText('Password')).toHaveFocus())
    expect(screen.getByLabelText('Password')).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByLabelText('Password')).toHaveAccessibleDescription('Use at least 12 characters. This one has 11.')
    expect(publicRequest).not.toHaveBeenCalled()
  })

  it('should_showRefusalAndCaption_when_inviteRefused', async () => {
    // Given
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(401, { detail: 'Invitation is not valid' })))
    open()
    // When
    submit()
    // Then
    expect(await screen.findByText('Invitation is not valid')).toBeInTheDocument()
    expect(screen.getByText('Check the code, and use the email it was sent to. If it still fails, ask for a new invite.')).toBeInTheDocument()
    await waitFor(() => expect(screen.getByRole('alert')).toHaveFocus())
  })

  it('should_attachServerFieldErrors_when_400', async () => {
    // Given
    publicRequest.mockRejectedValue(new ProblemError(parseProblem(400, {
      detail: 'Validation failed', errors: [{ field: 'email', message: 'must be a well-formed email address' }],
    })))
    open()
    // When
    submit()
    // Then
    expect(await screen.findByText('must be a well-formed email address')).toBeInTheDocument()
    expect(screen.getByLabelText('Email')).toHaveAccessibleDescription('must be a well-formed email address')
    expect(screen.getByLabelText('Email')).toHaveAttribute('aria-invalid', 'true')
    await waitFor(() => expect(screen.getByLabelText('Email')).toHaveFocus())
  })

  it('should_sendOnce_when_submittedTwiceInSameTick', async () => {
    // Given
    let resolve!: () => void
    publicRequest.mockReturnValue(new Promise<void>((done) => { resolve = done }))
    open()
    fireEvent.change(screen.getByLabelText('Invite code'), { target: { value: 'rpi_invite' } })
    fireEvent.change(screen.getByLabelText('Display name'), { target: { value: 'Sam' } })
    fireEvent.change(screen.getByLabelText('Email'), { target: { value: 'sam@example.com' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'twelve chars long' } })
    const form = screen.getByRole('button', { name: 'Create account' }).closest('form')!
    // When: two submits in the same tick
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    // Then
    await waitFor(() => expect(publicRequest).toHaveBeenCalledTimes(1))
    await act(async () => { resolve(); await Promise.resolve() })
    expect(publicRequest).toHaveBeenCalledTimes(1)
    // The resolved request goes on to read IndexedDB; let it settle, or it outlives jsdom's teardown.
    await waitFor(() => expect(screen.getByRole('button', { name: 'Create account' })).toBeEnabled())
  })

  it('should_prefillTheInviteCode_when_theLinkCarriesItInTheFragment', () => {
    // Given / When
    render(<MemoryRouter initialEntries={['/register#code=rpi_from_link']}><RegisterPage /></MemoryRouter>)
    // Then
    expect(screen.getByLabelText('Invite code')).toHaveValue('rpi_from_link')
  })

  it('should_leaveTheInviteCodeEmpty_when_thereIsNoFragment', () => {
    // Given / When
    render(<MemoryRouter initialEntries={['/register?share=x']}><RegisterPage /></MemoryRouter>)
    // Then
    expect(screen.getByLabelText('Invite code')).toHaveValue('')
  })
})
