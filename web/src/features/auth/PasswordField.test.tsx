import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import type { UseFormRegisterReturn } from 'react-hook-form'
import PasswordField from './PasswordField'

const registration: UseFormRegisterReturn = {
  name: 'password',
  onChange: () => Promise.resolve(),
  onBlur: () => Promise.resolve(),
  ref: () => undefined,
}

describe('PasswordField', () => {
  it('should_revealAndHidePassword_when_showToggled', async () => {
    // given
    const user = userEvent.setup()
    render(<PasswordField label="Password" autoComplete="current-password" registration={registration} />)
    const input = screen.getByLabelText('Password')

    // when
    await user.click(screen.getByRole('button', { name: 'Show password' }))

    // then
    expect(screen.getByRole('button', { name: 'Hide password' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'text')
    expect(screen.getByLabelText('Password')).toBe(input)

    // when
    await user.click(screen.getByRole('button', { name: 'Hide password' }))

    // then
    expect(screen.getByRole('button', { name: 'Show password' })).toHaveAttribute('aria-pressed', 'false')
    expect(screen.getByLabelText('Password')).toHaveAttribute('type', 'password')
    expect(screen.getByLabelText('Password')).toBe(input)
  })

  it('should_describeInputWithError_when_errorGiven', () => {
    // given / when
    render(<PasswordField label="Password" autoComplete="new-password" error="Use at least 12 characters." registration={registration} />)

    // then
    const input = screen.getByLabelText('Password')
    expect(input).toHaveAttribute('aria-invalid', 'true')
    expect(input.getAttribute('aria-describedby')).toContain('-error')
  })
})
