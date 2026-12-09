import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../db/schema'
import SessionsPage from './SessionsPage'

const BENCH_ID = '018f0000-0000-7000-8000-0000000000b1'
const PLACE_ID = '018f0000-0000-7000-8000-0000000000d3'
const OTHER_PLACE_ID = '018f0000-0000-7000-8000-0000000000d4'

// Friday 9 Oct 2026: the week of Mon 5 Oct is "This week", Mon 28 Sep "Last week".
beforeEach(async () => {
  vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-10-09T10:00:00') })
  await db.workoutSessions.clear()
  await db.routines.clear()
  await db.exercises.clear()
  await db.places.clear()
  await db.exercises.put({
    id: BENCH_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { id: BENCH_ID, name: 'Bench Press' },
  })
  await db.places.put({
    id: PLACE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Iron Vault', archived: false },
  })
  await db.places.put({
    id: OTHER_PLACE_ID,
    version: 1,
    updatedAt: '2026-06-01T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Home', archived: false },
  })
})

afterEach(() => vi.useRealTimers())

const session = (id: string, data: Record<string, unknown>) =>
  db.workoutSessions.put({
    id,
    version: 1,
    updatedAt: '2026-06-15T12:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: {
      id,
      version: 1,
      updatedAt: '2026-06-15T12:00:00Z',
      status: 'COMPLETED',
      completedAt: '2026-06-15T11:00:00Z',
      exercises: [],
      ...data,
    },
  })

/**
 * `MemoryRouter` keeps its history in memory and never touches `window.location`, so a test that
 * asserted on `window.location.search` would pass no matter what the screen wrote. This probe
 * renders the router's own location, which is the thing under test.
 */
function LocationProbe() {
  return <span data-testid="search">{useLocation().search}</span>
}

const renderAt = (path = '/sessions') =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <LocationProbe />
      <Routes>
        <Route path="/sessions" element={<SessionsPage />} />
      </Routes>
    </MemoryRouter>,
  )

describe('SessionsPage', () => {
  it('should_sayThereAreNoSessions_when_theMirrorIsEmpty', async () => {
    // given / when
    renderAt()

    // then
    expect(await screen.findByText('No sessions yet.')).toBeInTheDocument()
  })

  it('should_nameTheExercisesInARow_when_theSessionHasThem', async () => {
    // given: one catalogue entry and one by-name entry
    await session('s1', {
      performedOn: '2026-06-15',
      placeId: PLACE_ID,
      exercises: [
        { id: 'e1', exerciseId: BENCH_ID, orderIndex: 0, kind: 'STRENGTH', bodyweight: false, sets: [] },
        { id: 'e2', customName: 'Farmer Carry', orderIndex: 1, kind: 'STRENGTH', bodyweight: false, sets: [] },
      ],
    })

    // when
    renderAt()

    // then: a row says what was done, not only when
    expect(await screen.findByText(/Bench Press/)).toBeInTheDocument()
    expect(screen.getByText(/Farmer Carry/)).toBeInTheDocument()
  })

  it('should_applyTheFilterFromTheUrl_when_theScreenIsOpenedWithOne', async () => {
    // given
    await session('june', { performedOn: '2026-06-15' })
    await session('january', { performedOn: '2026-01-05' })

    // when: this is what the back button restores
    renderAt('/sessions?from=2026-06-01')

    // then
    const links = await screen.findAllByRole('link')
    expect(links.map((link) => link.getAttribute('href'))).toEqual(['/sessions/june'])
  })

  it('should_sayNothingMatches_when_aFilterExcludesEverything', async () => {
    // given
    await session('june', { performedOn: '2026-06-15' })

    // when
    renderAt('/sessions?from=2030-01-01')

    // then: never "No sessions yet" — that would be false and would hide the filter
    expect(await screen.findByText('No sessions match these filters.')).toBeInTheDocument()
    expect(screen.queryByText('No sessions yet.')).not.toBeInTheDocument()
  })

  it('should_writeTheFilterIntoTheUrl_when_oneIsChosen', async () => {
    // given
    await session('june', { performedOn: '2026-06-15', placeId: PLACE_ID })
    renderAt()
    await userEvent.click(await screen.findByRole('button', { name: 'Filters' }))
    await screen.findByRole('option', { name: 'Home' })

    // when: a different place than the one the fixture session carries, so it filters to nothing
    await userEvent.selectOptions(screen.getByLabelText('Place'), OTHER_PLACE_ID)

    // then: the URL is the state, so the back button and a reload both restore it
    expect(await screen.findByTestId('search')).toHaveTextContent(`placeId=${OTHER_PLACE_ID}`)
    expect(await screen.findByText('No sessions match these filters.')).toBeInTheDocument()
  })

  it('should_reportUnreadableRows_when_theMirrorHoldsOne', async () => {
    // given
    await session('good', { performedOn: '2026-06-15' })
    await db.workoutSessions.put({
      id: 'corrupt',
      version: 1,
      updatedAt: '2026-06-15T12:00:00Z',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { nonsense: true },
    })

    // when
    renderAt()

    // then: counted and said out loud, never silently dropped
    expect(await screen.findByText('1 session could not be read.')).toBeInTheDocument()
  })

  it('should_showWeekHeadersWithTotals_when_sessionsExist', async () => {
    // given: two sessions this week, one done set each (100 kg x 5)
    const set = { id: 's', setIndex: 0, setType: 'WORKING', completed: true, reps: 5, weightKg: 100, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }
    const squat = { id: 'e1', customName: 'Squat', orderIndex: 0, kind: 'STRENGTH', bodyweight: false, sets: [set] }
    await session('a', { performedOn: '2026-10-06', exercises: [squat] })
    await session('b', { performedOn: '2026-10-05', exercises: [squat] })
    await session('c', { performedOn: '2026-09-30' })

    // when
    renderAt()

    // then
    expect(await screen.findByRole('heading', { name: 'This week · 5–11 Oct' })).toBeInTheDocument()
    expect(screen.getByText('2 sessions · 2 sets · 1.0 t')).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Last week · 28 Sep–4 Oct' })).toBeInTheDocument()
    expect(screen.getByText('1 session · 0 sets')).toBeInTheDocument()
  })

  it('should_showARowsFacts_when_theSessionHasThem', async () => {
    // given
    const set = { id: 's', setIndex: 0, setType: 'WORKING', completed: true, reps: 5, weightKg: 100, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }
    await db.routines.put({
      id: 'r1', version: 1, updatedAt: '2026-06-01T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { id: 'r1', name: 'Push A', exercises: [] },
    })
    await session('a', {
      performedOn: '2026-10-06', routineId: 'r1', placeId: PLACE_ID, durationSeconds: 3840,
      exercises: ['A', 'B', 'C', 'D', 'E'].map((n, i) => ({
        id: `e${i}`, customName: n, orderIndex: i, kind: 'STRENGTH', bodyweight: false, sets: i === 0 ? [set] : [],
      })),
    })
    await session('b', { performedOn: '2026-10-05' })

    // when
    renderAt()

    // then
    const row = await screen.findByRole('link', { name: /Push A/ })
    expect(row).toHaveTextContent('Tue')
    expect(row).toHaveTextContent('6')
    expect(row).toHaveTextContent('Iron Vault · 1 h 04')
    expect(row).toHaveTextContent('A, B, C +2')
    expect(row).toHaveTextContent('0.5 t')
    expect(row).toHaveTextContent('1 set')
    // a session with no routine and no weight: "Session", and no tonnage figure
    const plain = screen.getByRole('link', { name: /Session/ })
    expect(plain).not.toHaveTextContent(/\bt\b/)
  })

  it('should_tagADraftAndShowItsStartTime_when_aSessionIsInProgress', async () => {
    // given
    await session('draft', {
      performedOn: '2026-10-09', status: 'DRAFT', completedAt: undefined, startedAt: '2026-10-09T08:05:00',
    })

    // when
    renderAt()

    // then
    const row = await screen.findByRole('link', { name: /In progress/ })
    expect(row).toHaveTextContent('started 08:05')
  })

  it('should_deriveDurationFromStamps_when_theServerHasNotSetOne', async () => {
    // given: completed offline, not yet synced, so no durationSeconds
    await session('a', {
      performedOn: '2026-10-06', placeId: PLACE_ID, startedAt: '2026-10-06T10:00:00Z', completedAt: '2026-10-06T10:58:00Z',
    })

    // when
    renderAt()

    // then
    expect(await screen.findByRole('link', { name: /Iron Vault · 58 min/ })).toBeInTheDocument()
  })

  it('should_notOfferRoutinesOrStartLinks', async () => {
    renderAt()
    await screen.findByText('No sessions yet.')
    expect(screen.queryByRole('link', { name: 'Routines' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Start' })).not.toBeInTheDocument()
  })

  it('should_showAClearableChipPerFilter_when_filtersAreActive', async () => {
    // given
    await session('a', { performedOn: '2026-06-15', placeId: PLACE_ID })
    renderAt(`/sessions?placeId=${PLACE_ID}&from=2026-06-01&exerciseId=${BENCH_ID}`)

    // then: each active filter is a chip with its own clear button
    expect(await screen.findByText('Iron Vault')).toBeInTheDocument()
    // The exercise name comes from its own live query, which can resolve after the place's.
    expect(await screen.findByText('Bench Press')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Filters (3)' })).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Clear place filter' }))

    // then: the URL drops only that dimension
    const search = await screen.findByTestId('search')
    expect(search).not.toHaveTextContent('placeId')
    expect(search).toHaveTextContent('from=2026-06-01')
    expect(screen.queryByRole('button', { name: 'Clear place filter' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Clear from date filter' })).toBeInTheDocument()
  })

  it('should_closeTheFilterSheet_when_showSessionsIsPressed', async () => {
    renderAt()
    await userEvent.click(await screen.findByRole('button', { name: 'Filters' }))
    expect(screen.getByRole('dialog', { name: 'Filters' })).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: 'Show sessions' }))

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})
