import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { formatIsoDay } from '../stats/dates'
import PendingDeletionBanner from './PendingDeletionBanner'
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

beforeEach(() => {
  setOnline(true)
})

afterEach(() => {
  setOnline(true)
  vi.restoreAllMocks()
})

// The profile is already loaded, as the banner meets it after the app's first read: no refetch on
// mount, so the only requests a test sees are the ones the banner itself makes.
function cachedClient(): QueryClient {
  return new QueryClient({ defaultOptions: { queries: { staleTime: Infinity } } })
}

describe('PendingDeletionBanner', () => {
  it('should_keepPendingBanner_when_cancelIsAttemptedOffline', async () => {
    // Given a cached pending date and an offline browser
    const user = userEvent.setup()
    const queryClient = cachedClient()
    queryClient.setQueryData(ACCOUNT_PROFILE_KEY, {
      deletionScheduledFor: '2026-10-27T00:00:00Z',
    })
    setOnline(false)
    const apiClient = clientWith()

    render(
      <QueryClientProvider client={queryClient}>
        <PendingDeletionBanner apiClient={apiClient} />
      </QueryClientProvider>,
    )

    await user.click(screen.getByRole('button', { name: 'Cancel deletion' }))

    // Then failed cancellation leaves the warning visible and sends no request
    expect(apiClient.request.mock.calls).toEqual([])
    expect(screen.getByText(/Your account will be deleted on/)).toBeVisible()
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Cancelling deletion needs a connection')
  })

  it('should_hideBanner_when_serverDateIsNullish', () => {
    // given: server reports null
    const queryClientNull = cachedClient()
    queryClientNull.setQueryData(ACCOUNT_PROFILE_KEY, { deletionScheduledFor: null })

    const { unmount } = render(
      <QueryClientProvider client={queryClientNull}>
        <PendingDeletionBanner apiClient={clientWith()} />
      </QueryClientProvider>,
    )

    // then
    expect(screen.queryByText(/Your account will be deleted on/)).not.toBeInTheDocument()
    unmount()

    // given: server reports undefined
    const queryClientUndefined = cachedClient()
    queryClientUndefined.setQueryData(ACCOUNT_PROFILE_KEY, { deletionScheduledFor: undefined })

    render(
      <QueryClientProvider client={queryClientUndefined}>
        <PendingDeletionBanner apiClient={clientWith()} />
      </QueryClientProvider>,
    )

    // then
    expect(screen.queryByText(/Your account will be deleted on/)).not.toBeInTheDocument()
  })

  it('should_formatDateInUtcCalendarDay_when_pendingDeletionExists', async () => {
    // given: instant near end of day UTC that falls on next day in eastern timezones
    const isoTimestamp = '2026-10-27T23:30:00Z'
    const expectedDay = formatIsoDay('2026-10-27')
    const queryClient = cachedClient()
    queryClient.setQueryData(ACCOUNT_PROFILE_KEY, { deletionScheduledFor: isoTimestamp })

    render(
      <QueryClientProvider client={queryClient}>
        <PendingDeletionBanner apiClient={clientWith()} />
      </QueryClientProvider>,
    )

    // then: formatted in UTC, not local timezone
    const message = await screen.findByText(`Your account will be deleted on ${expectedDay}.`)
    expect(message).toBeVisible()
  })

  it('should_cancelDeletionAndInvalidateQuery_when_online', async () => {
    // given: online user with pending deletion
    const user = userEvent.setup()
    const queryClient = cachedClient()
    queryClient.setQueryData(ACCOUNT_PROFILE_KEY, {
      deletionScheduledFor: '2026-10-27T00:00:00Z',
    })
    const apiClient = clientWith()
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries')

    render(
      <QueryClientProvider client={queryClient}>
        <PendingDeletionBanner apiClient={apiClient} />
      </QueryClientProvider>,
    )

    // when
    await user.click(screen.getByRole('button', { name: 'Cancel deletion' }))

    // then: DELETE sent, the profile re-read, and the banner gone once the server says nothing is
    // scheduled (the mocked /users/me omits the field, as the server does for null)
    expect(invalidateSpy.mock.calls).toEqual([[{ queryKey: ACCOUNT_PROFILE_KEY }]])
    await waitFor(() =>
      expect(screen.queryByText(/Your account will be deleted on/)).not.toBeInTheDocument(),
    )
    expect(apiClient.request.mock.calls).toEqual([
      ['/account/deletion', { method: 'DELETE' }],
      ['/users/me'],
    ])
  })
})
