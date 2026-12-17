import { onlineManager, QueryClient } from '@tanstack/react-query'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import QueryScope from '../api/QueryScope'
import { parseProblem, ProblemError } from '../api/problem'
import { db, SESSION_KEY } from '../db/schema'
import { identityOf } from '../features/auth/api'
import { useSession } from '../features/auth/hooks/useSession'
import { recordsKey } from '../features/stats/queries'
import type { PersonalRecord, RecordType } from '../features/stats/schema'
import { createTestQueryClient, queryWrapper } from '../test-utils/query'
import StatsPage from './StatsPage'

const { fetchProgression, fetchRecords } = vi.hoisted(() => ({
  fetchProgression: vi.fn(),
  fetchRecords: vi.fn(),
}))
vi.mock('../features/stats/api', () => ({ fetchProgression, fetchRecords }))

const DEADLIFT = '018f0000-0000-7000-8000-0000000000a1'
const BENCH = '018f0000-0000-7000-8000-0000000000b2'

const record = (
  exerciseId: string,
  exerciseName: string,
  recordType: RecordType,
  value: number,
  achievedOn: string,
  unit = 'kg',
): PersonalRecord => ({
  exerciseId,
  exerciseName,
  recordType,
  value,
  unit,
  achievedOn,
  sessionId: `session-${recordType}`,
  producingSet: null,
})

function deferred<T>() {
  let resolve: (value: T) => void = () => undefined
  const promise = new Promise<T>((settle) => {
    resolve = settle
  })
  return { promise, resolve }
}

const renderBoard = (client = createTestQueryClient()) =>
  render(
    <MemoryRouter>
      <StatsPage />
    </MemoryRouter>,
    { wrapper: queryWrapper(client) },
  )

/** Mirrors `App` exactly: session row → identity → scope → screen. */
function Harness() {
  const { user, loading } = useSession()
  if (loading) return null
  return (
    <QueryScope userId={identityOf(user ?? undefined)}>
      <MemoryRouter>
        <StatsPage />
      </MemoryRouter>
    </QueryScope>
  )
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.outbox.clear()
  await db.session.clear()
})

afterEach(() => {
  vi.restoreAllMocks()
  onlineManager.setOnline(true)
})

describe('StatsPage', () => {
  it('should_groupByExerciseNewestFirst_when_recordsArrive', async () => {
    // given: the bench record is the more recent one
    fetchRecords.mockResolvedValue([
      record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01'),
      record(DEADLIFT, 'Deadlift', 'MAX_WEIGHT', 160, '2026-08-01'),
      record(BENCH, 'Bench Press', 'EST_1RM', 100, '2026-09-01'),
    ])

    // when
    renderBoard()

    // then: a record set today is at the top when the user looks after training
    const names = await screen.findAllByRole('link', { name: /Bench Press|Deadlift/ })
    expect(names.map((link) => link.textContent)).toEqual([
      expect.stringContaining('Bench Press'),
      expect.stringContaining('Deadlift'),
    ])
  })

  it('should_showUpToTwoHeadlineRecordsInPriorityOrder_when_anExerciseHasMany', async () => {
    // given
    fetchRecords.mockResolvedValue([
      record(DEADLIFT, 'Deadlift', 'MAX_REPS', 12, '2026-08-01', 'reps'),
      record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01'),
      record(DEADLIFT, 'Deadlift', 'MAX_WEIGHT', 160, '2026-08-01'),
    ])

    // when
    renderBoard()

    // then: EST_1RM, MAX_WEIGHT, then no more — reps is present but third in priority
    const row = await screen.findByRole('link', { name: /Deadlift/ })
    expect(row).toHaveTextContent('e1RM 180 kg')
    expect(row).toHaveTextContent('Top weight 160 kg')
    expect(row).not.toHaveTextContent('Reps')
  })

  it('should_roundTheEstimateButNotTheTopWeight_when_theBoardShowsBoth', async () => {
    // given
    fetchRecords.mockResolvedValue([
      record(DEADLIFT, 'Deadlift', 'EST_1RM', 116.67, '2026-08-01'),
      record(DEADLIFT, 'Deadlift', 'MAX_WEIGHT', 116.67, '2026-08-01'),
    ])

    // when
    renderBoard()

    // then
    const row = await screen.findByRole('link', { name: /Deadlift/ })
    expect(row).toHaveTextContent('e1RM 116.5 kg')
    expect(row).toHaveTextContent('Top weight 116.67 kg')
  })

  it('should_linkEachRowToItsExercise_when_rendered', async () => {
    // given
    fetchRecords.mockResolvedValue([record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01')])

    // when
    renderBoard()

    // then
    expect(
      await screen.findByRole('link', { name: /Deadlift/ }),
    ).toHaveAttribute('href', `/stats/${DEADLIFT}`)
  })

  it('should_linkToMeasurements_when_theStatsBoardIsRendered', async () => {
    // Given
    fetchRecords.mockResolvedValue([])

    // When
    renderBoard()

    // Then
    expect(
      await screen.findByRole('link', { name: 'Body measurements' }),
    ).toHaveAttribute('href', '/stats/measurements')
  })

  it('should_linkToTheOfflineSymptomDiary_when_theStatsBoardIsRendered', async () => {
    // Given
    fetchRecords.mockResolvedValue([])

    // When
    renderBoard()

    // Then
    expect(
      await screen.findByRole('link', { name: 'Symptom diary' }),
    ).toHaveAttribute('href', '/stats/symptoms')
  })

  it('should_linkToTheMuscleBalanceReading_when_theStatsBoardIsRendered', async () => {
    // Given
    fetchRecords.mockResolvedValue([])

    // When
    renderBoard()

    // Then
    expect(
      await screen.findByRole('link', { name: 'Muscle balance' }),
    ).toHaveAttribute('href', '/stats/balance')
  })

  it('should_inviteTheUserToTrain_when_thereAreNoRecordsYet', async () => {
    // given
    fetchRecords.mockResolvedValue([])

    // when
    renderBoard()

    // then
    expect(
      await screen.findByText('No records yet — complete a session and your bests appear here.'),
    ).toBeInTheDocument()
  })

  it('should_sayItNeedsAConnection_when_offlineWithNothingCached', async () => {
    // given
    onlineManager.setOnline(false)
    fetchRecords.mockResolvedValue([])

    // when
    renderBoard()

    // then
    expect(await screen.findByText('Stats need a connection.')).toBeInTheDocument()
    expect(fetchRecords).not.toHaveBeenCalled()
  })

  it('should_keepTheNumbersAndOfferARetry_when_aRefreshFails', async () => {
    // given: the board was loaded earlier this launch, and the refresh on mount fails
    const client = createTestQueryClient()
    client.setQueryData(recordsKey(null), [record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01')])
    fetchRecords.mockRejectedValue(new ProblemError(parseProblem(503, {})))

    // when
    renderBoard(client)

    // then
    expect(await screen.findByText(/Couldn't refresh · as of \d{2}:\d{2}/)).toBeInTheDocument()
    expect(screen.getByText('Deadlift')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument()
  })

  it('should_stampLoadedDataOffline_when_connectivityDropsWhileTheBoardStaysMounted', async () => {
    // given: the records query completed successfully while the board stayed mounted
    fetchRecords.mockResolvedValue([record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01')])
    renderBoard()
    expect(await screen.findByText('Deadlift')).toBeInTheDocument()

    // when: a successful idle query does not become paused by itself
    act(() => onlineManager.setOnline(false))

    // then: removing the explicit connectivity subscription would leave the fresh-looking board
    expect(await screen.findByText(/Offline · as of \d{2}:\d{2}/)).toBeInTheDocument()
    expect(screen.getByText('Deadlift')).toBeInTheDocument()
  })

  it('should_warnThatSomeSessionsAreNotCounted_when_theOutboxHoldsSessions', async () => {
    // given
    await db.outbox.put({
      entityType: 'WORKOUT_SESSION',
      entityId: 'session-1',
      operation: 'UPSERT',
      baseVersion: null,
      clientUpdatedAt: '2026-09-11T10:00:00.000Z',
      queuedAt: '2026-09-11T10:00:00.000Z',
    })
    fetchRecords.mockResolvedValue([])

    // when
    renderBoard()

    // then
    expect(
      await screen.findByText("1 session on this device isn't synced yet and isn't counted."),
    ).toBeInTheDocument()
  })

  it('should_neverShowTheFirstUsersNumbers_when_theSignedInUserChanges', async () => {
    // given: user A is signed in, and their board is on screen
    await db.session.put({ key: SESSION_KEY, user: { id: 'user-a' }, accessToken: 'a', refreshToken: 'a' })
    fetchRecords.mockResolvedValueOnce([record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01')])
    render(<Harness />)
    expect(await screen.findByText('Deadlift')).toBeInTheDocument()

    // when: the session row becomes user B, whose fetch has not answered yet
    const pending = deferred<PersonalRecord[]>()
    fetchRecords.mockReturnValueOnce(pending.promise)
    const clear = vi.spyOn(QueryClient.prototype, 'clear')
    await db.session.put({ key: SESSION_KEY, user: { id: 'user-b' }, accessToken: 'b', refreshToken: 'b' })

    // then: B waits on their own fetch. With one client shared between the two users, A's board
    // is served from cache here and this assertion is what fails.
    expect(await screen.findByRole('status', { name: 'Loading' })).toBeInTheDocument()
    expect(screen.queryByText('Deadlift')).not.toBeInTheDocument()

    pending.resolve([record(BENCH, 'Bench Press', 'EST_1RM', 100, '2026-09-01')])
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
    // And the replaced client is emptied, not merely left unreachable.
    expect(clear).toHaveBeenCalledTimes(1)
  })

  it('should_refetch_when_theRetryIsPressed', async () => {
    // given
    fetchRecords.mockRejectedValue(new ProblemError(parseProblem(500, { detail: 'Boom.' })))
    renderBoard()
    await screen.findByText('Boom.')
    fetchRecords.mockResolvedValue([record(DEADLIFT, 'Deadlift', 'EST_1RM', 180, '2026-08-01')])

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Retry' }))

    // then
    expect(await screen.findByText('Deadlift')).toBeInTheDocument()
  })
})


it('should_announceAreaDescriptions_when_statsLoads', () => {
  fetchRecords.mockResolvedValue([])
  renderBoard()
  expect(screen.getByRole('link', { name: 'Muscle balance' })).toHaveAccessibleDescription('Hard sets per muscle, per week')
  expect(screen.getByRole('link', { name: 'Body measurements' })).toHaveAccessibleDescription('Weight, body fat and tape')
  expect(screen.getByRole('link', { name: 'Symptom diary' })).toHaveAccessibleDescription('Pain and niggles · private')
})

it('should_offerRecoveryBesideMuscleBalance_when_openingStats', () => {
  // Given/When
  fetchRecords.mockResolvedValue([])
  renderBoard()

  // Then
  const balance = screen.getByRole('link', { name: 'Muscle balance' })
  const recovery = screen.getByRole('link', { name: 'Recovery' })
  expect(balance.nextElementSibling).toBe(recovery)
  expect(recovery).toHaveAttribute('href', '/stats/recovery')
  expect(recovery).toHaveAccessibleDescription('See which muscles are ready to train.')
})
