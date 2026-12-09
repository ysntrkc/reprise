import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { createApiClient, type TokenStore } from '../../api/client'
import { ProblemError } from '../../api/problem'
import { fetchProgression, fetchRecords } from './api'
import { StatsSchemaError } from './schema'

const BASE = 'http://api.test/api/v1'
const EXERCISE = '018f2c00-0000-7000-8000-000000000001'

const tokens: TokenStore = {
  read: () => Promise.resolve({ accessToken: 'access', refreshToken: 'refresh' }),
  write: () => Promise.resolve(),
  clear: () => Promise.resolve(),
}
const api = createApiClient({ baseUrl: BASE, tokens })

const server = setupServer()
beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const progressionBody = {
  exerciseId: EXERCISE,
  exerciseName: 'Bench Press',
  metric: 'TOTAL_VOLUME',
  unit: 'kg',
  points: [],
}

describe('fetchProgression', () => {
  it('should_sendTheExerciseMetricAndRange_when_fetching', async () => {
    // given
    // `null as …`, not `: … = null`: a variable assigned only inside a callback would otherwise stay
    // narrowed to `null` at the assertion below, and `seen?.toString()` fails to typecheck.
    let seen = null as URLSearchParams | null
    server.use(
      http.get(`${BASE}/analytics/progression`, ({ request }) => {
        seen = new URL(request.url).searchParams
        return HttpResponse.json(progressionBody)
      }),
    )

    // when
    const result = await fetchProgression(api, {
      exerciseId: EXERCISE,
      metric: 'TOTAL_VOLUME',
      from: '2026-05-11',
      to: '2026-08-11',
    })

    // then
    expect(seen?.toString()).toBe(`exerciseId=${EXERCISE}&metric=TOTAL_VOLUME&from=2026-05-11&to=2026-08-11`)
    expect(result.exerciseName).toBe('Bench Press')
  })

  it('should_omitTheBounds_when_theRangeIsUnbounded', async () => {
    // given
    // `null as …`, not `: … = null`: a variable assigned only inside a callback would otherwise stay
    // narrowed to `null` at the assertion below, and `seen?.toString()` fails to typecheck.
    let seen = null as URLSearchParams | null
    server.use(
      http.get(`${BASE}/analytics/progression`, ({ request }) => {
        seen = new URL(request.url).searchParams
        return HttpResponse.json(progressionBody)
      }),
    )

    // when
    await fetchProgression(api, { exerciseId: EXERCISE, metric: 'TOTAL_VOLUME', from: null, to: null })

    // then: repeated query parameters are rejected while blank optional bounds are read as absent
    expect(seen?.toString()).toBe(`exerciseId=${EXERCISE}&metric=TOTAL_VOLUME`)
  })

  it('should_rejectWithASchemaError_when_theBodyIsUnreadable', async () => {
    // given
    server.use(http.get(`${BASE}/analytics/progression`, () => HttpResponse.json({ points: 'nope' })))

    // when / then
    await expect(
      fetchProgression(api, { exerciseId: EXERCISE, metric: 'DURATION', from: null, to: null }),
    ).rejects.toBeInstanceOf(StatsSchemaError)
  })

  it('should_rejectWithTheProblem_when_theExerciseIsNotVisible', async () => {
    // given
    server.use(
      http.get(`${BASE}/analytics/progression`, () =>
        HttpResponse.json({ status: 404, title: 'Not Found', detail: 'No such exercise' }, { status: 404 }),
      ),
    )

    // when / then
    const failure = fetchProgression(api, { exerciseId: EXERCISE, metric: 'DURATION', from: null, to: null })
    await expect(failure).rejects.toBeInstanceOf(ProblemError)
    await expect(failure).rejects.toMatchObject({ problem: { status: 404 } })
  })
})

describe('fetchRecords', () => {
  it('should_requestEveryExercise_when_noExerciseIdIsGiven', async () => {
    // given
    let seen = null as string | null
    server.use(
      http.get(`${BASE}/analytics/personal-records`, ({ request }) => {
        seen = new URL(request.url).search
        return HttpResponse.json({ items: [] })
      }),
    )

    // when
    const result = await fetchRecords(api, null)

    // then
    expect(seen).toBe('')
    expect(result).toEqual([])
  })

  it('should_requestOneExercise_when_anExerciseIdIsGiven', async () => {
    // given
    let seen = null as string | null
    server.use(
      http.get(`${BASE}/analytics/personal-records`, ({ request }) => {
        seen = new URL(request.url).searchParams.get('exerciseId')
        return HttpResponse.json({ items: [] })
      }),
    )

    // when
    await fetchRecords(api, EXERCISE)

    // then
    expect(seen).toBe(EXERCISE)
  })
})
