import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { parseProblem, ProblemError } from '../api/problem'
import { db, SESSION_KEY } from '../db/schema'
import SettingsPasswordPage from './SettingsPasswordPage'

const { request, publicRequest } = vi.hoisted(() => ({ request: vi.fn(), publicRequest: vi.fn() }))
vi.mock('../api/instance', () => ({ api: { request, publicRequest } }))

const current = 'old horse battery'
const next = 'correct horse staple'

function problem(status: number, body: Record<string, unknown> = {}, retryAfter: string | null = null) {
  return new ProblemError(parseProblem(status, { status, title: 'x', detail: 'x', errors: [], ...body }, retryAfter))
}

function submit(newPassword = next) {
  fireEvent.change(screen.getByLabelText('Current password'), { target: { value: current } })
  fireEvent.change(screen.getByLabelText('New password'), { target: { value: newPassword } })
  fireEvent.click(screen.getByRole('button', { name: 'Change password' }))
}

async function open() {
  render(<MemoryRouter><SettingsPasswordPage /></MemoryRouter>)
  await screen.findByRole('heading', { name: 'Change password', level: 1 })
}

beforeEach(async () => {
  request.mockReset().mockResolvedValue(undefined)
  publicRequest.mockReset().mockResolvedValue({
    accessToken: 'new-a',
    refreshToken: 'new-r',
    expiresIn: 900,
    user: { id: 'u1', email: 'sam@example.com' },
  })
  await db.session.clear()
  await db.meta.clear()
  await db.session.put({
    key: SESSION_KEY,
    user: { id: 'u1', email: 'sam@example.com' },
    accessToken: 'old-a',
    refreshToken: 'old-r',
  })
})

describe('SettingsPasswordPage', () => {
  it('should_showWrongPasswordAndKeepTheUserSignedIn_when_theCurrentPasswordIsRefused', async () => {
    // given
    request.mockRejectedValue(problem(403, { code: 'CURRENT_PASSWORD_INCORRECT', detail: 'Current password is incorrect' }))
    await open()

    // when
    submit()

    // then: the field is marked and focused, nothing signed out, nothing wiped
    expect(await screen.findByText('Current password is not right')).toBeInTheDocument()
    expect(screen.getByLabelText('Current password')).toHaveFocus()
    expect(publicRequest).not.toHaveBeenCalled()
    expect((await db.session.get(SESSION_KEY))?.accessToken).toBe('old-a')
  })

  it('should_signInAgainAndConfirm_when_thePasswordIsChanged', async () => {
    // given
    await open()

    // when
    submit()

    // then
    expect(await screen.findByRole('status')).toHaveTextContent('Password changed. Other devices will need to sign in again.')
    expect(request).toHaveBeenCalledWith('/users/me/password', {
      method: 'PUT',
      body: JSON.stringify({ currentPassword: current, newPassword: next }),
    })
    expect(publicRequest).toHaveBeenCalledWith('/auth/login', {
      method: 'POST',
      body: JSON.stringify({ email: 'sam@example.com', password: next }),
    })
    expect(screen.getByRole('link', { name: 'Back to Settings' })).toHaveAttribute('href', '/settings')
  })

  it('should_refuseOnTheClient_when_theNewPasswordIsUnder12Characters', async () => {
    // given
    await open()

    // when
    submit('too short')

    // then
    expect(await screen.findByText('Use at least 12 characters. This one has 9.')).toBeInTheDocument()
    expect(screen.getByLabelText('New password')).toHaveFocus()
    expect(request).not.toHaveBeenCalled()
  })

  it('should_showTheCountdownAndHoldTheButton_when_tooManyAttempts', async () => {
    // given
    request.mockRejectedValue(problem(429, { code: 'RATE_LIMITED', retryAfterSeconds: 760 }, '760'))
    await open()

    // when
    submit()

    // then: the same notice and wait the sign-in forms show
    expect(await screen.findByRole('alert')).toHaveTextContent('Try again in 12:40')
    await waitFor(() => expect(screen.getByRole('button', { name: 'Change password' })).toBeDisabled())
  })

  it('should_carryTheEmailInAHiddenUsernameField_when_itRenders', async () => {
    // given / when
    await open()

    // then: so the keychain updates the right saved password
    await waitFor(() => expect(document.querySelector('input[autocomplete="username"]')).toHaveValue('sam@example.com'))
  })
})
