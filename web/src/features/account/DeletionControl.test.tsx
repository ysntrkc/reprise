import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { ProblemError } from '../../api/problem'
import DeletionControl, { DELETION_CONSEQUENCES } from './DeletionControl'
import { ACCOUNT_PROFILE_KEY } from './queries'

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

function clientWith(response: unknown = {}): ApiClient & {
  request: ReturnType<typeof vi.fn>
  download: ReturnType<typeof vi.fn>
} {
  return {
    request: vi.fn().mockResolvedValue(response),
    download: vi.fn().mockRejectedValue(new Error('not used')),
  } as never
}

function profileQueryClient(deletionScheduledFor: string | null = null) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { staleTime: Infinity } } })
  queryClient.setQueryData(ACCOUNT_PROFILE_KEY, { deletionScheduledFor })
  return queryClient
}

beforeEach(() => {
  setOnline(true)
})

afterEach(() => {
  setOnline(true)
  vi.restoreAllMocks()
})

describe('DeletionControl', () => {
  it('should_hideDeleteButton_when_deletionIsAlreadyScheduled', () => {
    // Given the profile cache already has a scheduled deletion.
    const queryClient = profileQueryClient('2026-10-27T00:00:00Z')

    // When the control renders.
    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={clientWith()} />
      </QueryClientProvider>,
    )

    // Then the user sees the cancellation route instead of a redundant delete action.
    expect(
      screen.getByText(
        'Your account is scheduled for deletion. Use Cancel deletion at the top of the screen to keep it.',
      ),
    ).toBeVisible()
    expect(screen.queryByRole('button', { name: 'Delete my account' })).not.toBeInTheDocument()
  })

  it('should_showScheduledMessage_when_postSucceedsAndProfileRefreshes', async () => {
    // Given the current profile has no deletion date.
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    const apiClient = clientWith()
    apiClient.request.mockResolvedValue({ deletionScheduledFor: '2026-10-27T00:00:00Z' })
    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // When the user submits a valid deletion request.
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))
    await user.type(screen.getByLabelText(/password/i), 'valid-password')
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // Then the refreshed profile hides the delete action.
    expect(
      await screen.findByText(
        'Your account is scheduled for deletion. Use Cancel deletion at the top of the screen to keep it.',
      ),
    ).toBeVisible()
    expect(screen.queryByRole('button', { name: 'Delete my account' })).not.toBeInTheDocument()
    expect(apiClient.request.mock.calls).toEqual([
      [
        '/account/deletion',
        { method: 'POST', body: JSON.stringify({ currentPassword: 'valid-password' }) },
      ],
      ['/users/me'],
    ])
  })

  it('should_requirePasswordAfterConsequences_when_requestingDeletion', async () => {
    // given: signed-in user viewing Settings
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries')
    const apiClient = clientWith({ deletionScheduledFor: '2026-10-27T00:00:00Z' })

    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // when: user first taps the deletion button
    expect(screen.queryByText(DELETION_CONSEQUENCES)).not.toBeInTheDocument()
    expect(screen.queryByLabelText(/password/i)).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // then: consequences revealed along with password input and final confirm button
    expect(screen.getByText(DELETION_CONSEQUENCES)).toBeVisible()
    const passwordInput = screen.getByLabelText(/password/i)
    expect(passwordInput).toBeVisible()

    // when: user enters password and submits
    await user.type(passwordInput, 'valid-password')
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // then: exactly one POST sent with password, and queries invalidated
    const expectedCall = [
      '/account/deletion',
      { method: 'POST', body: JSON.stringify({ currentPassword: 'valid-password' }) },
    ]
    expect(apiClient.request.mock.calls).toEqual([expectedCall, ['/users/me']])
    expect(invalidateSpy.mock.calls).toEqual([[{ queryKey: ACCOUNT_PROFILE_KEY }]])
    expect(screen.queryByText(DELETION_CONSEQUENCES)).not.toBeInTheDocument()
  })

  it('should_showIncorrectPassword_when_serverRefusesWith403', async () => {
    // Given: API refuses the password re-check without expiring the session.
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    const apiClient = clientWith()
    apiClient.request.mockRejectedValue(
      new ProblemError({
        status: 403,
        title: 'Current password incorrect',
        detail: 'Current password is incorrect',
        errors: [],
      }),
    )

    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // When: user taps first button, enters password and submits.
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))
    await user.type(screen.getByLabelText(/password/i), 'wrong-password')
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // Then: the error appears inline after one POST and the password can be corrected.
    const expectedCall = [
      '/account/deletion',
      { method: 'POST', body: JSON.stringify({ currentPassword: 'wrong-password' }) },
    ]
    expect(apiClient.request.mock.calls).toEqual([expectedCall])
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Current password is incorrect')
    expect(screen.getByText(DELETION_CONSEQUENCES)).toBeVisible()
    expect(screen.getByLabelText(/password/i)).toBeEnabled()
  })

  it('should_showInlineProblemErrorMessage_when_serverReturns409Or422', async () => {
    // given: API rejects with 422 last admin ProblemError
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    const apiClient = clientWith()
    apiClient.request.mockRejectedValue(
      new ProblemError({
        status: 422,
        title: 'Business Rule Violation',
        detail: 'Cannot delete the last admin account',
        errors: [],
      }),
    )

    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // when: user confirms deletion
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))
    await user.type(screen.getByLabelText(/password/i), 'password')
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // then: error shown inline
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Cannot delete the last admin account')
  })

  it('should_refuseDeletionRequestAndShowOfflineError_when_offline', async () => {
    // given: browser is offline
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    const apiClient = clientWith()
    setOnline(false)

    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // when: user attempts submission
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))
    await user.type(screen.getByLabelText(/password/i), 'password')
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))

    // then: no network request sent and offline error is visible
    expect(apiClient.request.mock.calls).toEqual([])
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Requesting deletion needs a connection')
  })

  it('should_closeConfirmationAndReset_when_cancelIsClicked', async () => {
    // given
    const user = userEvent.setup()
    const queryClient = profileQueryClient()
    render(
      <QueryClientProvider client={queryClient}>
        <DeletionControl apiClient={clientWith()} />
      </QueryClientProvider>,
    )

    // when
    await user.click(screen.getByRole('button', { name: 'Delete my account' }))
    expect(screen.getByText(DELETION_CONSEQUENCES)).toBeVisible()
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    // then
    expect(screen.queryByText(DELETION_CONSEQUENCES)).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Delete my account' })).toBeVisible()
  })
})
