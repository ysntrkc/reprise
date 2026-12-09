import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'
import { parseProblem, ProblemError } from './problem'

describe('parseProblem', () => {
  it('should_readEveryField_when_givenAFullProblemDocument', () => {
    // given
    const body = {
      type: 'https://reprise.io/errors/validation',
      title: 'Validation failed',
      status: 400,
      detail: 'name must not be blank',
      code: 'VALIDATION_FAILED',
      traceId: '5118d8e7-c65',
      errors: [{ field: 'name', message: 'must not be blank' }],
    }

    // when
    const problem = parseProblem(400, body)

    // then
    expect(problem.status).toBe(400)
    expect(problem.type).toBe('https://reprise.io/errors/validation')
    expect(problem.title).toBe('Validation failed')
    expect(problem.code).toBe('VALIDATION_FAILED')
    expect(problem.traceId).toBe('5118d8e7-c65')
    expect(problem.errors).toEqual([{ field: 'name', message: 'must not be blank' }])
  })

  it('should_keepTheProblemType_when_theClientMustDistinguishTwoConflicts', () => {
    // Given
    const body = {
      type: 'https://reprise.io/errors/version-conflict',
      title: 'Conflict',
      detail: 'The row changed',
    }

    // When
    const problem = parseProblem(409, body)

    // Then
    expect(problem.type).toBe('https://reprise.io/errors/version-conflict')
  })

  it('should_stillProduceAProblem_when_theBodyIsNotJson', () => {
    // given: a proxy or gateway answered with HTML, which is exactly when a user most needs a
    // message rather than a thrown TypeError deep inside the client
    const body = '<html>502 Bad Gateway</html>'

    // when
    const problem = parseProblem(502, body)

    // then
    expect(problem.status).toBe(502)
    expect(problem.title).toBeTruthy()
    expect(problem.detail).toContain('502')
    expect(problem.errors).toEqual([])
  })

  it('should_defaultErrorsToAnEmptyArray_when_theDocumentOmitsThem', () => {
    // given: the common case — 404 carries no field errors
    const body = { title: 'Not Found', status: 404, detail: 'No such routine' }

    // when
    const problem = parseProblem(404, body)

    // then: an absent array must not become undefined, or every caller needs a null check
    expect(problem.errors).toEqual([])
  })

  it('should_dropMalformedEntries_when_theErrorsArrayIsNotFieldShaped', () => {
    // given: never trust external data — a mis-shaped entry must not reach the UI as {}
    const body = { title: 'Bad', status: 400, errors: [{ field: 'name' }, 'nope', { field: 'x', message: 'y' }] }

    // when
    const problem = parseProblem(400, body)

    // then
    expect(problem.errors).toEqual([{ field: 'x', message: 'y' }])
  })

  it('should_readRetryAfterSeconds_when_bodyCarriesIt', () => {
    // given / when
    const problem = parseProblem(429, { retryAfterSeconds: 272 })

    // then
    expect(problem.retryAfterSeconds).toBe(272)
  })

  it('should_fallBackToHeader_when_bodyLacksRetryAfterSeconds', () => {
    // given / when
    const problem = parseProblem(429, {}, '90')

    // then
    expect(problem.retryAfterSeconds).toBe(90)
  })

  it.each([-1, 1.5, 'x'])(
    'should_omitRetryAfterSeconds_when_valueIsNegativeOrNotAnInteger',
    (retryAfterSeconds) => {
      // given / when
      const problem = parseProblem(429, { retryAfterSeconds })

      // then
      expect(problem.retryAfterSeconds).toBeUndefined()
    },
  )

  it.each([
    ['null', null],
    ['an array', [1, 2, 3]],
    ['a bare string of HTML', '<html>502 Bad Gateway</html>'],
    ['a number', 502],
    ['a document whose title is a number', { title: 7, status: 400 }],
    ['a document whose title is an object', { title: { en: 'Bad' }, status: 400 }],
    ['a document whose errors is not an array', { title: 'Bad', status: 400, errors: 'nope' }],
    ['a document whose errors contains null', { title: 'Bad', status: 400, errors: [null] }],
  ])('should_produceAUsableProblemAndNotThrow_when_theBodyIs_%s', (_label, body) => {
    // given: a shape the server never promises, but a proxy, a gateway, or a later version of
    // the API can still deliver

    // when
    const problem = parseProblem(400, body)

    // then: the invariants every consumer relies on — nothing throws, every field the callers
    // read is a string of the right type, and errors is always an array so no caller needs a
    // null check
    expect(problem.status).toBe(400)
    expect(typeof problem.title).toBe('string')
    expect(problem.title.length).toBeGreaterThan(0)
    expect(typeof problem.detail).toBe('string')
    expect(problem.errors).toEqual([])
  })
})

describe('ProblemError', () => {
  it('should_carryTheProblemAndAReadableMessage_when_thrown', () => {
    // given
    const problem = parseProblem(409, { title: 'Conflict', status: 409, detail: 'stale version' })

    // when
    const error = new ProblemError(problem)

    // then
    expect(error).toBeInstanceOf(Error)
    expect(error.problem.status).toBe(409)
    expect(error.message).toContain('stale version')
  })
})

// The Android app runs these same files (contract/README.md): a rule changed here is changed there.
const problemCases = (
  JSON.parse(readFileSync(join(import.meta.dirname, '../../../contract/problem-parsing.json'), 'utf8')) as {
    parseProblem: { name: string; status: number; body: unknown; retryAfterHeader?: string; expected: unknown }[]
  }
).parseProblem

describe('contract/problem-parsing.json', () => {
  it.each(problemCases)('should_parse_when_$name', ({ status, body, retryAfterHeader, expected }) => {
    // given / when: through JSON, so a field the parser leaves undefined reads as absent
    const problem: unknown = JSON.parse(JSON.stringify(parseProblem(status, body, retryAfterHeader)))

    // then
    expect(problem).toEqual(expected)
  })
})
