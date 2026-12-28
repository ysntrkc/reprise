import { act, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { parseProblem, ProblemError } from '../api/problem'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import type { MetricType, PersonalRecord, Progression, RecordType } from '../features/stats/schema'
import { createTestQueryClient, queryWrapper } from '../test-utils/query'
import StatsExercisePage from './StatsExercisePage'

const { fetchProgression, fetchRecords } = vi.hoisted(() => ({
  fetchProgression: vi.fn(),
  fetchRecords: vi.fn(),
}))
vi.mock('../features/stats/api', () => ({ fetchProgression, fetchRecords }))

const DEADLIFT = '018f0000-0000-7000-8000-0000000000a1'

const record = (recordType: RecordType, value = 180, unit = 'kg'): PersonalRecord => ({
  exerciseId: DEADLIFT,
  exerciseName: 'Deadlift',
  recordType,
  value,
  unit,
  achievedOn: '2026-08-15',
  sessionId: 'session-2',
  producingSet: null,
})

const progression = (metric: MetricType, values: number[]): Progression => ({
  exerciseId: DEADLIFT,
  exerciseName: 'Deadlift',
  metric,
  unit: 'kg',
  points: values.map((value, index) => ({
    date: `2026-08-${String(index + 1).padStart(2, '0')}`,
    value,
    sessionId: `session-${index}`,
    changePercent: index === 0 ? null : 5,
  })),
  trend: null,
})

/** Shows the query string, so a URL round-trip can be asserted from the rendered output. */
function Search() {
  return <span data-testid="search">{useLocation().search}</span>
}

function renderPage(path = `/stats/${DEADLIFT}`) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Search />
      <Routes>
        <Route path="/stats" element={<p>the board</p>} />
        <Route path="/stats/:exerciseId" element={<StatsExercisePage />} />
      </Routes>
    </MemoryRouter>,
    { wrapper: queryWrapper(createTestQueryClient()) },
  )
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.outbox.clear()
  // The device's own calendar day, constructed locally so the assertions below hold in any zone.
  vi.setSystemTime(new Date(2026, 8, 11, 12, 0, 0))
  fetchRecords.mockResolvedValue([record('EST_1RM'), record('MAX_VOLUME', 5400)])
  fetchProgression.mockResolvedValue(progression('EST_ONE_REP_MAX', [100, 110]))
})

afterEach(() => {
  vi.useRealTimers()
})

describe('StatsExercisePage', () => {
  it('should_refuseWithoutAskingTheServer_when_theIdIsNotAUuid', async () => {
    // given / when: a hand-edited URL is a boundary
    renderPage('/stats/not-a-uuid')

    // then
    expect(await screen.findByText('No stats for this exercise.')).toBeInTheDocument()
    expect(fetchRecords).not.toHaveBeenCalled()
    expect(fetchProgression).not.toHaveBeenCalled()
  })

  it('should_saySoDifferently_when_theExerciseIsUnknownRatherThanUntrained', async () => {
    // given: the 404 case
    fetchRecords.mockRejectedValue(new ProblemError(parseProblem(404, {})))

    // when
    renderPage()

    // then
    expect(await screen.findByText('No stats for this exercise.')).toBeInTheDocument()
  })

  it('should_saySoDifferently_when_theExerciseIsVisibleButHasNoHistory', async () => {
    // given: a 200 with no records — a different fact from the 404 above, and sub-project 9 §9
    // requires it to read differently
    fetchRecords.mockResolvedValue([])

    // when
    renderPage()

    // then
    expect(await screen.findByText('No sessions logged yet.')).toBeInTheDocument()
    expect(fetchProgression).not.toHaveBeenCalled()
  })

  it('should_showRecordsWithoutAChart_when_onlyMaxRepsExists', async () => {
    // given: MAX_REPS is a valid record, but it cannot select one of the progression strategies
    fetchRecords.mockResolvedValue([record('MAX_REPS', 12, 'reps')])

    // when
    renderPage()

    // then: changing the old no-metric branch back to NO_HISTORY would hide this real best
    expect(await screen.findByRole('heading', { name: 'Records' })).toBeInTheDocument()
    expect(within(screen.getByRole('list')).getByText('12 reps')).toBeInTheDocument()
    expect(screen.queryByText('No sessions logged yet.')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'e1RM' })).not.toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(fetchProgression).not.toHaveBeenCalled()
  })

  it('should_offerOnlyProvenMetricsAndDefaultToTheFirst_when_recordsArrive', async () => {
    // given / when: EST_1RM and MAX_VOLUME are held; MAX_WEIGHT and MAX_DURATION are not
    renderPage()

    // then
    expect(await screen.findByRole('button', { name: 'e1RM' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Volume' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Top set' })).not.toBeInTheDocument()
    expect(fetchProgression).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({ exerciseId: DEADLIFT, metric: 'EST_ONE_REP_MAX', from: null, to: null }),
    )
  })

  it('should_putTheMetricInTheUrlAndFetchIt_when_anotherIsChosen', async () => {
    // given
    renderPage()
    await screen.findByRole('button', { name: 'Volume' })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Volume' }))

    // then: the default metric is the absence of the parameter; this one is not the default
    expect(screen.getByTestId('search')).toHaveTextContent('metric=TOTAL_VOLUME')
    expect(fetchProgression).toHaveBeenLastCalledWith(
      expect.anything(),
      expect.objectContaining({ metric: 'TOTAL_VOLUME' }),
    )
  })

  it('should_restoreTheViewFromTheUrl_when_openedWithAMetricAndRange', async () => {
    // given / when: reload and back navigation both arrive this way
    renderPage(`/stats/${DEADLIFT}?metric=TOTAL_VOLUME&range=3m`)

    // then
    expect(await screen.findByRole('button', { name: 'Volume' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: '3M' })).toHaveAttribute('aria-pressed', 'true')
    expect(fetchProgression).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({ metric: 'TOTAL_VOLUME', from: '2026-06-11', to: '2026-09-11' }),
    )
  })

  it('should_fallBackToTheDefault_when_theUrlNamesAMetricThisExerciseCannotOffer', async () => {
    // given / when: an unreadable parameter never errors and never blanks the screen
    renderPage(`/stats/${DEADLIFT}?metric=DURATION`)

    // then
    expect(await screen.findByRole('button', { name: 'e1RM' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('should_askForTheChosenBounds_when_aCustomRangeIsApplied', async () => {
    // given
    renderPage()
    await screen.findByRole('button', { name: 'Custom' })
    await userEvent.click(screen.getByRole('button', { name: 'Custom' }))
    // An empty pair never reaches the endpoint: Apply is disabled until both dates parse.
    expect(screen.getByRole('button', { name: 'Apply' })).toBeDisabled()
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-07-01' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-08-31' } })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Apply' }))

    // then
    expect(screen.getByTestId('search')).toHaveTextContent('range=custom')
    expect(fetchProgression).toHaveBeenLastCalledWith(
      expect.anything(),
      expect.objectContaining({ from: '2026-07-01', to: '2026-08-31' }),
    )
  })

  it('should_saySoAndKeepTheControls_when_theRangeHoldsNoSessions', async () => {
    // given
    fetchProgression.mockResolvedValue(progression('EST_ONE_REP_MAX', []))

    // when
    renderPage()

    // then: a different sentence again from "no sessions logged yet", and the range stays usable
    expect(await screen.findByText('No sessions in this range.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '3M' })).toBeInTheDocument()
  })

  it('should_listTheExercisesRecords_when_theyArrive', async () => {
    // given / when
    renderPage()

    // then: scoped to the records list, not the hero, which (in this fixture) reads out a
    // different metric (e1RM) and so never collides — but scoping states the intent regardless.
    expect(await screen.findByRole('heading', { name: 'Records' })).toBeInTheDocument()
    expect(within(screen.getByRole('list')).getByText('5,400 kg')).toBeInTheDocument()
  })

  it('should_linkBackToTheBoard_when_rendered', async () => {
    // given / when
    renderPage()

    // then
    expect(await screen.findByRole('link', { name: 'All stats' })).toHaveAttribute('href', '/stats')
  })

  it('should_carryTheTouchFloor_when_theBackLinkIsRendered', async () => {
    // given / when: the normal, records-loaded state
    renderPage()

    // then
    const link = await screen.findByRole('link', { name: 'All stats' })
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(link).toHaveClass(token)
    }
  })

  it('should_carryTheTouchFloor_when_theIdIsInvalid', async () => {
    // given / when: the fallback state's own back link, not only the normal one
    renderPage('/stats/not-a-uuid')

    // then
    const link = await screen.findByRole('link', { name: 'All stats' })
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(link).toHaveClass(token)
    }
  })
})

describe('StatsExercisePage strength after time off', () => {
  const seedSession = (performedOn: string) =>
    db.workoutSessions.put({
      id: `session-${performedOn}`,
      version: 1,
      updatedAt: '2026-08-12T10:00:00Z',
      clientUpdatedAt: null,
      deletedAt: null,
      data: {
        status: 'COMPLETED',
        performedOn,
        exercises: [{ exerciseId: DEADLIFT, sets: [{ setType: 'WORKING', completed: true, weightKg: 100, reps: 1 }] }],
      },
    })

  afterEach(async () => {
    await db.workoutSessions.clear()
  })

  it('should_countDaysOffFromTheDevicesLocalDay_when_theExerciseRestedForAMonth', async () => {
    // Given: the device's local day is 11 Sep 2026 and the deadlift was last trained on 12 Aug
    await seedSession('2026-08-12')
    // When
    renderPage()
    // Then
    const card = await screen.findByRole('region', { name: 'After time off' })
    expect(within(card).getByText('Last trained 12 Aug 2026 · 30 days ago')).toBeInTheDocument()
    expect(within(card).getByText('90–100 kg')).toBeInTheDocument()
  })

  it('should_keepTheCard_when_theRecordsCannotLoad', async () => {
    // Given: the server refuses, but the mirror holds the history
    await seedSession('2026-08-12')
    fetchRecords.mockRejectedValue(new Error('offline'))
    // When
    renderPage()
    // Then: the card sits outside the records state
    expect(await screen.findByRole('region', { name: 'After time off' })).toBeInTheDocument()
  })

  it('should_showNoCard_when_theExerciseWasTrainedThisWeek', async () => {
    // Given
    await seedSession('2026-09-08')
    // When
    renderPage()
    await screen.findByRole('heading', { name: 'Deadlift' })
    // Let the mirror read settle before asserting an absence.
    await act(() => new Promise((resolve) => setTimeout(resolve, 50)))
    // Then
    expect(screen.queryByRole('region', { name: 'After time off' })).not.toBeInTheDocument()
  })
})
