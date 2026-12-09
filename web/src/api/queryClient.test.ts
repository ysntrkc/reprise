import { onlineManager } from '@tanstack/react-query'
import { afterEach, describe, expect, it } from 'vitest'
import { SessionExpiredError } from './client'
import { parseProblem, ProblemError } from './problem'
import { createQueryClient, MAX_RETRIES, shouldRetry } from './queryClient'

const problem = (status: number) => new ProblemError(parseProblem(status, {}))

afterEach(() => {
  // onlineManager is a module singleton; a test that leaves it offline pauses every later query.
  onlineManager.setOnline(true)
})

describe('shouldRetry', () => {
  it('should_notRetry_when_theServerAnsweredA4xx', () => {
    // given / when / then: a 4xx names a fact about the request that a second attempt cannot change
    expect(shouldRetry(0, problem(404))).toBe(false)
    expect(shouldRetry(0, problem(400))).toBe(false)
  })

  it('should_retryUpToTheDefault_when_theServerAnsweredA5xx', () => {
    // given / when / then
    expect(shouldRetry(0, problem(503))).toBe(true)
    expect(shouldRetry(MAX_RETRIES - 1, problem(503))).toBe(true)
    expect(shouldRetry(MAX_RETRIES, problem(503))).toBe(false)
  })

  it('should_retry_when_theNetworkFailed', () => {
    // given / when / then: fetch rejects with a TypeError when no response arrived at all
    expect(shouldRetry(0, new TypeError('Failed to fetch'))).toBe(true)
  })

  it('should_notRetry_when_theSessionExpired', () => {
    // given / when / then: an expired session is App's to handle — useSession routes to login
    expect(shouldRetry(0, new SessionExpiredError())).toBe(false)
  })
})

describe('createQueryClient', () => {
  it('should_keepDataForTheWholeLaunch_when_created', () => {
    // given / when
    const client = createQueryClient()

    // then: the default five-minute gcTime would drop a chart loaded before the gym
    expect(client.getDefaultOptions().queries?.gcTime).toBe(Infinity)
    expect(client.getDefaultOptions().queries?.retry).toBe(shouldRetry)
  })

  it('should_retryWithoutBackoff_when_aRetryDelayIsGiven', () => {
    // given / when
    const client = createQueryClient({ retryDelay: 0 })

    // then
    expect(client.getDefaultOptions().queries?.retryDelay).toBe(0)
  })
})
