import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useNavigate } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { db } from '../db/schema'
import type { MetricType, PersonalRecord, Progression } from '../features/stats/schema'
import { createTestQueryClient, queryWrapper } from '../test-utils/query'
import StatsExercisePage from './StatsExercisePage'

const { fetchProgression, fetchRecords } = vi.hoisted(() => ({
  fetchProgression: vi.fn(),
  fetchRecords: vi.fn(),
}))
vi.mock('../features/stats/api', () => ({ fetchProgression, fetchRecords }))

const DEADLIFT = '018f0000-0000-7000-8000-0000000000a1'
const SQUAT = '018f0000-0000-7000-8000-0000000000b2'

const records = (exerciseId: string, exerciseName: string): PersonalRecord[] => [
  {
    exerciseId,
    exerciseName,
    recordType: 'EST_1RM',
    value: 180,
    unit: 'kg',
    achievedOn: '2026-08-15',
    sessionId: `${exerciseId}-record-session`,
    producingSet: null,
  },
  {
    exerciseId,
    exerciseName,
    recordType: 'MAX_VOLUME',
    value: 5300,
    unit: 'kg',
    achievedOn: '2026-08-14',
    sessionId: `${exerciseId}-volume-session`,
    producingSet: null,
  },
]

const progression = (
  exerciseId: string,
  exerciseName: string,
  metric: MetricType,
  values: number[],
): Progression => ({
  exerciseId,
  exerciseName,
  metric,
  unit: 'kg',
  points: values.map((value, index) => ({
    date: `2026-08-${String(index + 1).padStart(2, '0')}`,
    value,
    sessionId: `${exerciseId}-session-${index}`,
    changePercent: index === 0 ? null : 5,
  })),
  trend: null,
})

function NavigateToSquat() {
  const navigate = useNavigate()
  return <button type="button" onClick={() => void navigate(`/stats/${SQUAT}`)}>Next exercise</button>
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={[`/stats/${DEADLIFT}`]}>
      <NavigateToSquat />
      <Routes>
        <Route path="/stats/:exerciseId" element={<StatsExercisePage />} />
      </Routes>
    </MemoryRouter>,
    { wrapper: queryWrapper(createTestQueryClient()) },
  )
}

async function findHeroText(text: string) {
  return within(await screen.findByTestId('stats-hero')).getByText((_, element) => element?.tagName === 'P' && element.textContent === text)
}

beforeEach(async () => {
  vi.clearAllMocks()
  await db.outbox.clear()
  fetchRecords.mockImplementation((_api, exerciseId: string) =>
    exerciseId === DEADLIFT ? records(DEADLIFT, 'Deadlift') : records(SQUAT, 'Back Squat'))
  fetchProgression.mockImplementation((_api, query: { exerciseId: string; metric: MetricType }) =>
    query.exerciseId === DEADLIFT
      ? progression(
          DEADLIFT,
          'Deadlift',
          query.metric,
          query.metric === 'TOTAL_VOLUME' ? [4000, 5400] : [100, 110],
        )
      : progression(SQUAT, 'Back Squat', query.metric, [200, 220]))
})

describe('StatsExercisePage selection', () => {
  it('should_readOutTheLatestPoint_when_theChartLoads', async () => {
    // given / when
    renderPage()

    // then
    expect(await findHeroText('110 kg')).toBeInTheDocument()
  })

  it('should_returnToTheLatestPoint_when_theMetricChanges', async () => {
    // given: an earlier e1RM point is selected
    renderPage()
    await findHeroText('110 kg')
    await userEvent.click(screen.getByRole('img', { name: /^e1RM/ }))
    expect(await findHeroText('100 kg')).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Volume' }))

    // then: the new series starts at its latest point rather than retaining index zero
    expect(await findHeroText('5,400 kg')).toBeInTheDocument()
  })

  it('should_returnToTheLatestPoint_when_aMetricIsReopenedAfterAnotherMetric', async () => {
    // given: a prior e1RM selection is held before a user visits Volume
    renderPage()
    await findHeroText('110 kg')
    await userEvent.click(screen.getByRole('img', { name: /^e1RM/ }))
    expect(await findHeroText('100 kg')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Volume' }))
    expect(await findHeroText('5,400 kg')).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'e1RM' }))

    // then: retaining the old e1RM key/index pair would incorrectly restore its earlier point
    expect(await findHeroText('110 kg')).toBeInTheDocument()
  })

  it('should_returnToTheLatestPoint_when_theExerciseChangesOnTheRetainedRoute', async () => {
    // given: the retained route instance holds an earlier selection for Deadlift
    renderPage()
    await findHeroText('110 kg')
    await userEvent.click(screen.getByRole('img', { name: /^e1RM/ }))
    expect(await findHeroText('100 kg')).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Next exercise' }))

    // then: Back Squat starts at its latest point, not Deadlift's retained index zero
    expect(await findHeroText('220 kg')).toBeInTheDocument()
  })
})
