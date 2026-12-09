import { QueryClient } from '@tanstack/react-query'
import { SessionExpiredError } from './client'
import { ProblemError } from './problem'
// Seeds onlineManager from navigator.onLine before any client exists (spec §3).
import './online'

/** TanStack Query's own default, restated so `shouldRetry` can keep it while refusing a 4xx. */
export const MAX_RETRIES = 3

/**
 * A 4xx names a fact about the request — this exercise is not visible to you, this parameter is
 * wrong — and a second attempt cannot change it; retrying only delays the screen that says so. An
 * expired session is `App`'s to handle: `useSession` stops reporting a user and the router moves to
 * login.
 */
export function shouldRetry(failureCount: number, error: unknown): boolean {
  if (error instanceof SessionExpiredError) return false
  if (error instanceof ProblemError && error.problem.status < 500) return false
  return failureCount < MAX_RETRIES
}

export type QueryClientOptions = { retryDelay?: number }

/**
 * `gcTime: Infinity` because the default five minutes would drop a chart loaded before the user
 * walked into the gym, which is the one case the in-memory cache exists for (spec S1). The cache
 * still dies with the page, and with the user: `QueryScope` replaces the whole client when the
 * signed-in user changes.
 *
 * `staleTime: 0`: every mount refetches when online, while the previous data stays on screen.
 */
export function createQueryClient(options: QueryClientOptions = {}): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        gcTime: Infinity,
        staleTime: 0,
        retry: shouldRetry,
        ...(options.retryDelay === undefined ? {} : { retryDelay: options.retryDelay }),
      },
    },
  })
}
