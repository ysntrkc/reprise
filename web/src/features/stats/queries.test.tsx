import { onlineManager } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { parseProblem, ProblemError } from '../../api/problem'
import { MAX_RETRIES } from '../../api/queryClient'
import { createTestQueryClient, queryWrapper } from '../../test-utils/query'
import type { ProgressionQuery } from './api'
import { useAllRecords, useExerciseRecords, useProgression } from './queries'
import type { MetricType, PersonalRecord, Progression } from './schema'

const { fetchProgression, fetchRecords } = vi.hoisted(() => ({
  fetchProgression: vi.fn(),
  fetchRecords: vi.fn(),
}))
vi.mock('./api', () => ({ fetchProgression, fetchRecords }))

const DEADLIFT = '018f0000-0000-7000-8000-0000000000a1'
const BENCH = '018f0000-0000-7000-8000-0000000000b2'

const query = (exerciseId: string, metric: MetricType = 'EST_ONE_REP_MAX'): ProgressionQuery => ({
  exerciseId,
  metric,
  from: null,
  to: null,
})

const progression = (exerciseId: string, exerciseName: string): Progression => ({
  exerciseId,
  exerciseName,
  metric: 'EST_ONE_REP_MAX',
  unit: 'kg',
  points: [],
  trend: null,
})

const record = (exerciseName: string): PersonalRecord => ({
  exerciseId: DEADLIFT,
  exerciseName,
  recordType: 'EST_1RM',
  value: 100,
  unit: 'kg',
  achievedOn: '2026-09-01',
  sessionId: '018f0000-0000-7000-8000-0000000000c3',
  producingSet: null,
})

/** A promise this test resolves by hand, to hold a fetch pending across a rerender. */
function deferred<T>() {
  let resolve: (value: T) => void = () => undefined
  const promise = new Promise<T>((settle) => {
    resolve = settle
  })
  return { promise, resolve }
}

const wrapper = () => queryWrapper(createTestQueryClient())

beforeEach(() => {
  vi.clearAllMocks()
})

afterEach(() => {
  // A module singleton: a test that left it offline would pause every later query.
  onlineManager.setOnline(true)
})

describe('useAllRecords', () => {
  it('should_askForEveryExercise_when_theBoardLoads', async () => {
    // given
    fetchRecords.mockResolvedValue([record('Deadlift')])

    // when
    const { result } = renderHook(() => useAllRecords(), { wrapper: wrapper() })

    // then: `null` is the board's "no exercise filter" (spec S2)
    await waitFor(() => expect(result.current.data).toHaveLength(1))
    expect(fetchRecords).toHaveBeenCalledWith(expect.anything(), null)
  })

  it('should_pauseRatherThanFail_when_offlineWithNothingCached', async () => {
    // given: a cold launch with no network — onlineManager is seeded from navigator.onLine
    onlineManager.setOnline(false)
    fetchRecords.mockResolvedValue([])

    // when
    const { result } = renderHook(() => useAllRecords(), { wrapper: wrapper() })

    // then: paused, not errored — the screen reads this as "Stats need a connection"
    await waitFor(() => expect(result.current.fetchStatus).toBe('paused'))
    expect(result.current.status).toBe('pending')
    expect(fetchRecords).not.toHaveBeenCalled()
  })
})

describe('useExerciseRecords', () => {
  it('should_notFetch_when_noExerciseIsSelected', () => {
    // given / when
    const { result } = renderHook(() => useExerciseRecords(null), { wrapper: wrapper() })

    // then
    expect(fetchRecords).not.toHaveBeenCalled()
    expect(result.current.fetchStatus).toBe('idle')
  })

  it('should_notShowTheBoardsRecords_when_noExerciseIsSelected', async () => {
    // given: the board's own query is cached under ['stats','records','all'] in the same client
    fetchRecords.mockResolvedValue([record('Deadlift')])
    const client = createTestQueryClient()

    // when: the disabled per-exercise query lives beside it
    const { result } = renderHook(
      () => ({ board: useAllRecords(), selected: useExerciseRecords(null) }),
      { wrapper: queryWrapper(client) },
    )

    // then: a disabled query keyed `recordsKey(null)` would serve the whole board here
    await waitFor(() => expect(result.current.board.data).toHaveLength(1))
    expect(result.current.selected.data).toBeUndefined()
  })
})

describe('useProgression', () => {
  it('should_fetchAgainUnderANewKey_when_theMetricChanges', async () => {
    // given
    fetchProgression.mockResolvedValue(progression(DEADLIFT, 'Deadlift'))
    const { rerender } = renderHook((metric: MetricType) => useProgression(query(DEADLIFT, metric)), {
      wrapper: wrapper(),
      initialProps: 'EST_ONE_REP_MAX' as MetricType,
    })
    await waitFor(() => expect(fetchProgression).toHaveBeenCalledTimes(1))

    // when
    rerender('TOTAL_VOLUME')

    // then
    await waitFor(() => expect(fetchProgression).toHaveBeenCalledTimes(2))
    expect(fetchProgression.mock.calls.map((call) => (call[1] as ProgressionQuery).metric)).toEqual([
      'EST_ONE_REP_MAX',
      'TOTAL_VOLUME',
    ])
  })

  it('should_keepThePreviousChart_when_onlyTheMetricChanges', async () => {
    // given
    fetchProgression.mockResolvedValueOnce(progression(DEADLIFT, 'Deadlift'))
    const { result, rerender } = renderHook(
      (metric: MetricType) => useProgression(query(DEADLIFT, metric)),
      { wrapper: wrapper(), initialProps: 'EST_ONE_REP_MAX' as MetricType },
    )
    await waitFor(() => expect(result.current.data).toBeDefined())

    // when: the next metric has not answered yet
    const pending = deferred<Progression>()
    fetchProgression.mockReturnValueOnce(pending.promise)
    rerender('TOTAL_VOLUME')

    // then: the same exercise's previous chart holds the layout, marked as placeholder
    await waitFor(() => expect(result.current.isPlaceholderData).toBe(true))
    expect(result.current.data?.exerciseName).toBe('Deadlift')
    pending.resolve(progression(DEADLIFT, 'Deadlift'))
  })

  it('should_neverShowThePreviousExercisesChart_when_theExerciseChanges', async () => {
    // given: /stats/:a and /stats/:b are one component instance — bare keepPreviousData would
    // draw A's line under B's name for the render before B answers
    fetchProgression.mockResolvedValueOnce(progression(DEADLIFT, 'Deadlift'))
    const { result, rerender } = renderHook(
      (exerciseId: string) => useProgression(query(exerciseId)),
      { wrapper: wrapper(), initialProps: DEADLIFT },
    )
    await waitFor(() => expect(result.current.data?.exerciseName).toBe('Deadlift'))

    // when
    const pending = deferred<Progression>()
    fetchProgression.mockReturnValueOnce(pending.promise)
    rerender(BENCH)

    // then
    expect(result.current.data).toBeUndefined()
    pending.resolve(progression(BENCH, 'Bench Press'))
    await waitFor(() => expect(result.current.data?.exerciseName).toBe('Bench Press'))
  })

  it('should_notFetch_when_thereIsNoQueryYet', () => {
    // given / when: no metric is offered until the records answer, so the query is `null`
    const { result } = renderHook(() => useProgression(null), { wrapper: wrapper() })

    // then
    expect(fetchProgression).not.toHaveBeenCalled()
    expect(result.current.fetchStatus).toBe('idle')
  })

  it('should_notRetry_when_theServerAnswered404', async () => {
    // given
    fetchProgression.mockRejectedValue(new ProblemError(parseProblem(404, {})))

    // when
    const { result } = renderHook(() => useProgression(query(DEADLIFT)), { wrapper: wrapper() })

    // then: a 404 is a fact about the exercise; retrying only delays the sentence saying so
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(fetchProgression).toHaveBeenCalledTimes(1)
  })

  it('should_retry_when_theServerAnswered503', async () => {
    // given
    fetchProgression.mockRejectedValue(new ProblemError(parseProblem(503, {})))

    // when
    const { result } = renderHook(() => useProgression(query(DEADLIFT)), { wrapper: wrapper() })

    // then
    await waitFor(() => expect(result.current.isError).toBe(true))
    expect(fetchProgression).toHaveBeenCalledTimes(MAX_RETRIES + 1)
  })
})
