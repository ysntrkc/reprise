import { describe, expect, it } from 'vitest'
import { ProblemError, parseProblem } from '../../api/problem'
import { classifyAuthFailure } from './authFailure'

describe('classifyAuthFailure', () => {
  it('should_defaultToSixtySeconds_when_rateProblemHasNoRetryAfter', () => {
    // given
    const caught = new ProblemError(parseProblem(429, { detail: 'Slow down' }))

    // when
    const result = classifyAuthFailure(caught)

    // then
    expect(result).toEqual({ kind: 'rate', retryAfterSeconds: 60 })
  })

  it('should_preserveDetail_when_problemIsUnauthorized', () => {
    // given
    const caught = new ProblemError(parseProblem(401, { detail: 'Email or password is incorrect' }))

    // when
    const result = classifyAuthFailure(caught)

    // then
    expect(result).toMatchObject({ kind: 'problem', status: 401, detail: 'Email or password is incorrect' })
  })

  it('should_classifyAsNetwork_when_gatewayProblemHasNoIdentity', () => {
    // given
    const caught = new ProblemError(parseProblem(502, 'bad gateway'))

    // when
    const result = classifyAuthFailure(caught)

    // then
    expect(result).toEqual({ kind: 'network' })
  })

  it('should_preserveProblem_when_serverProblemHasTraceId', () => {
    // given
    const caught = new ProblemError(parseProblem(500, { detail: 'Unexpected', traceId: 'trace-1' }))

    // when
    const result = classifyAuthFailure(caught)

    // then
    expect(result).toMatchObject({ kind: 'problem', status: 500, detail: 'Unexpected' })
  })

  it('should_classifyAsNetwork_when_fetchRejects', () => {
    // given / when
    const result = classifyAuthFailure(new TypeError('Failed to fetch'))

    // then
    expect(result).toEqual({ kind: 'network' })
  })
})
