import { act, render, screen, waitFor, within } from '@testing-library/react'
import { onlineManager } from '@tanstack/react-query'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { parseProblem, ProblemError } from '../api/problem'
import { db } from '../db/schema'
import { progressionKey, recordsKey } from '../features/stats/queries'
import type { PersonalRecord, Progression } from '../features/stats/schema'
import { createTestQueryClient, queryWrapper } from '../test-utils/query'
import StatsExercisePage from './StatsExercisePage'

const { fetchProgression, fetchRecords } = vi.hoisted(() => ({
  fetchProgression: vi.fn(),
  fetchRecords: vi.fn(),
}))
vi.mock('../features/stats/api', () => ({ fetchProgression, fetchRecords }))

const DEADLIFT = '018f0000-0000-7000-8000-0000000000a1'
const QUERY = {
  exerciseId: DEADLIFT,
  metric: 'EST_ONE_REP_MAX' as const,
  from: null,
  to: null,
}
const RECORDS: PersonalRecord[] = [{
  exerciseId: DEADLIFT,
  exerciseName: 'Deadlift',
  recordType: 'EST_1RM',
  value: 180,
  unit: 'kg',
  achievedOn: '2026-08-15',
  sessionId: 'record-session',
  producingSet: null,
}]
const PROGRESSION: Progression = {
  exerciseId: DEADLIFT,
  exerciseName: 'Deadlift',
  metric: 'EST_ONE_REP_MAX',
  unit: 'kg',
  points: [
    { date: '2026-08-01', value: 100, sessionId: 'session-1', changePercent: null },
    { date: '2026-08-15', value: 110, sessionId: 'session-2', changePercent: 10 },
  ],
  trend: null,
}

function deferred<T>() {
  let resolve: (value: T) => void = () => undefined
  const promise = new Promise<T>((settle) => {
    resolve = settle
  })
  return { promise, resolve }
}

function renderCachedPage(options: {
  records?: PersonalRecord[]
  recordsUpdatedAt?: number
  progressionUpdatedAt?: number
} = {}) {
  const client = createTestQueryClient()
  client.setQueryData(recordsKey(DEADLIFT), options.records ?? RECORDS, { updatedAt: options.recordsUpdatedAt })
  client.setQueryData(progressionKey(QUERY), PROGRESSION, { updatedAt: options.progressionUpdatedAt })
  return render(
    <MemoryRouter initialEntries={[`/stats/${DEADLIFT}`]}>
      <Routes>
        <Route path="/stats/:exerciseId" element={<StatsExercisePage />} />
      </Routes>
    </MemoryRouter>,
    { wrapper: queryWrapper(client) },
  )
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.outbox.clear()
  fetchRecords.mockResolvedValue(RECORDS)
  fetchProgression.mockResolvedValue(PROGRESSION)
})

afterEach(() => {
  // onlineManager is a module singleton; leave later query tests with their normal connectivity.
  onlineManager.setOnline(true)
})

describe('StatsExercisePage cached query states', () => {
  it('should_dimTheCachedRecords_when_theirRefreshIsInFlight', async () => {
    // given: records were loaded earlier this launch and their mount refresh is still pending
    const pending = deferred<PersonalRecord[]>()
    fetchRecords.mockReturnValue(pending.promise)

    // when
    renderCachedPage()

    // then: dropping the records-query refreshing state must leave this section undimmed
    const heading = await screen.findByRole('heading', { name: 'Records' })
    expect(heading.closest('section')).toHaveClass('opacity-60')
    pending.resolve(RECORDS)
  })

  it('should_showAsOfAndRetry_when_onlyTheRecordsRefreshFails', async () => {
    // given: progression refreshes successfully, while cached records fail independently
    const recordsUpdatedAt = new Date(2026, 8, 11, 10, 32).getTime()
    fetchRecords.mockRejectedValue(new ProblemError(parseProblem(400, { detail: 'Records failed.' })))

    // when
    renderCachedPage({ recordsUpdatedAt })

    // then: ignoring recordsState after readiness would render neither stale time nor retry
    expect(await screen.findByText("Couldn't refresh · as of 10:32")).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument()
    expect(within(screen.getByRole('list')).getByText('180 kg')).toBeInTheDocument()
  })

  it('should_showOneStaleNotice_when_bothCachedQueriesFailToRefresh', async () => {
    // given: both independently cached responses fail their background refresh
    const updatedAt = new Date(2026, 8, 11, 10, 32).getTime()
    const error = new ProblemError(parseProblem(400, { detail: 'Refresh failed.' }))
    fetchRecords.mockRejectedValue(error)
    fetchProgression.mockRejectedValue(error)

    // when
    renderCachedPage({ recordsUpdatedAt: updatedAt, progressionUpdatedAt: updatedAt })

    // then: two identical notices and two Retry controls would not identify anything useful
    const notices = await screen.findAllByText("Couldn't refresh · as of 10:32")
    expect(notices).toHaveLength(1)
    const retries = screen.getAllByRole('button', { name: 'Retry' })
    expect(retries).toHaveLength(1)
    await userEvent.click(retries[0] as HTMLElement)
    await waitFor(() => {
      expect(fetchRecords).toHaveBeenCalledTimes(2)
      expect(fetchProgression).toHaveBeenCalledTimes(2)
    })
  })

  it('should_keepNoHistoryAndRetry_when_cachedEmptyRecordsFailToRefresh', async () => {
    // given: empty records were a successful answer earlier, but the next refresh cannot reach it
    const updatedAt = new Date(2026, 8, 11, 10, 32).getTime()
    fetchRecords.mockRejectedValue(new ProblemError(parseProblem(400, { detail: 'Records failed.' })))

    // when
    renderCachedPage({ records: [], recordsUpdatedAt: updatedAt })

    // then: the empty state still needs the freshness and recovery affordances of other cache data
    expect(await screen.findByText('No sessions logged yet.')).toBeInTheDocument()
    expect(await screen.findAllByText("Couldn't refresh · as of 10:32")).toHaveLength(1)
    fetchRecords.mockResolvedValue([])
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))
    await waitFor(() => expect(fetchRecords).toHaveBeenCalledTimes(2))
  })

  it('should_stampLoadedDataOffline_when_connectivityDropsWhileThePageStaysMounted', async () => {
    // given: both records and progression have already answered on the mounted page
    renderCachedPage()
    expect(await screen.findByRole('heading', { name: 'Records' })).toBeInTheDocument()

    // when: Query observers stay idle here, so only an explicit onlineManager subscription re-renders
    act(() => onlineManager.setOnline(false))

    // then
    expect(await screen.findByText(/Offline · as of \d{2}:\d{2}/)).toBeInTheDocument()
    expect(within(screen.getByRole('list')).getByText('180 kg')).toBeInTheDocument()
  })
})
