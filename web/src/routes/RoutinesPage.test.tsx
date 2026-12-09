import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { db, SYNC_META_KEY } from '../db/schema'
import { duplicateRoutine } from '../features/routine/writes'
import RoutinesPage from './RoutinesPage'
import { renderWithQuery } from '../test-utils/query'

const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('../api/instance', () => ({ api: { request } }))

// The real implementation serves every test by default; one test overrides it with
// `mockRejectedValueOnce` to exercise the failure path without disturbing the rest.
vi.mock('../features/routine/writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/routine/writes')>()
  return { ...actual, duplicateRoutine: vi.fn(actual.duplicateRoutine) }
})

beforeEach(async () => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  window.dispatchEvent(new Event('online'))
  request.mockReset().mockResolvedValue({ items: [] })
  await Promise.all([db.routines.clear(), db.workoutSessions.clear(), db.meta.clear(), db.places.clear(), db.exercises.clear(), db.outbox.clear()])
  localStorage.removeItem('reprise.welcome.done')
})

function renderPage() {
  return renderWithQuery(
    <MemoryRouter>
      <RoutinesPage />
    </MemoryRouter>,
  )
}

describe('RoutinesPage', () => {
  it('should_showLoading_when_theReadHasNotResolvedYet', () => {
    // given: nothing seeded — the very first render happens before the IndexedDB read settles

    // when
    renderPage()

    // then: undefined must read as loading, not as an empty list
    expect(screen.getByText('Loading…')).toBeInTheDocument()
  })

  it('should_showAnEmptyState_when_theReadResolvesToNoRoutines', async () => {
    // given: nothing in the table — resolved-and-empty, a different state than not-yet-resolved
    // when
    renderPage()

    // then
    await waitFor(() => expect(screen.getByText('No routines yet.')).toBeInTheDocument())
  })

  it('should_listRoutinesSortedByName_when_someExist', async () => {
    // given
    await db.routines.bulkPut([
      { id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Push Day' } },
      { id: 'r2', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Pull Day' } },
    ])

    // when
    renderPage()

    // then
    await waitFor(() =>
      expect(screen.getAllByRole('button', { name: /Day/ }).map((link) => link.querySelector('span')?.textContent)).toEqual(['Pull Day', 'Push Day']),
    )
  })

  it('should_hideArchivedRoutines_when_listingByDefault', async () => {
    // given
    await db.routines.bulkPut([
      { id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Active', archived: false } },
      { id: 'r2', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Archived', archived: true } },
    ])

    // when
    renderPage()

    // then
    await waitFor(() => expect(screen.getByText('Active')).toBeInTheDocument())
    expect(screen.queryByText('Archived')).not.toBeInTheDocument()
  })

  it('should_linkToTheNewRoutineRoute_when_creatingARoutine', async () => {
    // given
    renderPage()

    // when / then
    await waitFor(() => expect(screen.getByRole('link', { name: '+ New routine' })).toHaveAttribute('href', '/routines/new'))
  })

  it('should_revealArchivedRoutines_when_theToggleIsTurnedOn', async () => {
    // given
    const user = userEvent.setup()
    await db.routines.bulkPut([
      { id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Active', archived: false } },
      { id: 'r2', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Archived', archived: true } },
    ])
    renderPage()
    await waitFor(() => expect(screen.getByText('Active')).toBeInTheDocument())

    // when
    await user.click(screen.getByRole('button', { name: /Show archived/ }))

    // then
    await waitFor(() => expect(screen.getByText('Archived')).toBeInTheDocument())
  })

  // Fix round 2, finding 8: spec §7 requires archived routines "rendered muted **and below the
  // active ones**". The muting shipped; the ordering did not — the sort was by name alone, so an
  // archived "Ankle Rehab" interleaved above an active "Push Day" and the list stopped reading as
  // "what I train" followed by "what I used to train".
  it('should_sortArchivedRoutinesBelowActiveOnes_when_archivedAreShown', async () => {
    // given: names chosen so a name-only sort puts the archived ones first
    const user = userEvent.setup()
    await db.routines.bulkPut([
      { id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Ankle Rehab', archived: true } },
      { id: 'r2', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Push Day', archived: false } },
      { id: 'r3', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Bench Only', archived: true } },
      { id: 'r4', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Leg Day', archived: false } },
    ])
    renderPage()
    await waitFor(() => expect(screen.getByText('Push Day')).toBeInTheDocument())

    // when
    await user.click(screen.getByRole('button', { name: /Show archived/ }))

    // then: both active routines first, each block still alphabetical within itself
    await waitFor(() =>
      expect(screen.getAllByRole('button', { name: /Rehab|Day|Only/ }).map((link) => link.querySelector('span')?.textContent)).toEqual([
        'Leg Day',
        'Push Day',
        'Ankle Rehab',
        'Bench Only',
      ]),
    )
  })

  it('should_addACopy_when_duplicatingARoutine', async () => {
    // given
    const user = userEvent.setup()
    await db.routines.put({
      id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Push Day', exercises: [] },
    })
    renderPage()
    await waitFor(() => expect(screen.getByText('Push Day')).toBeInTheDocument())

    // when
    await user.click(screen.getByRole('button', { name: /Push Day/ }))
    await user.click(await screen.findByRole('button', { name: 'More' }))
    await user.click(screen.getByRole('button', { name: 'Duplicate' }))

    // then
    await waitFor(() => expect(screen.getByText('Push Day (copy)')).toBeInTheDocument())
  })

  it('should_surfaceTheFailureAndKeepTheList_when_aDuplicateCannotBeWritten', async () => {
    // given
    const user = userEvent.setup()
    await db.routines.put({
      id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Push Day', exercises: [] },
    })
    vi.mocked(duplicateRoutine).mockRejectedValueOnce(new Error('nope'))
    renderPage()
    await waitFor(() => expect(screen.getByText('Push Day')).toBeInTheDocument())

    // when
    await user.click(screen.getByRole('button', { name: /Push Day/ }))
    await user.click(await screen.findByRole('button', { name: 'More' }))
    await user.click(screen.getByRole('button', { name: 'Duplicate' }))

    // then: a silent failure would look exactly like a successful duplicate that had not synced yet
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/Could not duplicate/))
    expect(screen.getAllByText('Push Day').length).toBeGreaterThan(0)
  })

  it('should_showTheInstallNoticeAboveRoutines_when_iPhoneSafariIsNotStandalone', async () => {
    // given
    localStorage.removeItem('reprise.install.dismissed')
    const agent = vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue('Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1')

    // when
    renderPage()

    // then
    const notice = await screen.findByRole('region', { name: /Add Reprise to your Home Screen/ })
    expect(notice.compareDocumentPosition(screen.getByRole('heading', { name: 'Routines' })) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Not now' }))
    expect(screen.getByRole('heading', { name: 'Today' })).toHaveFocus()
    agent.mockRestore()
  })
})

const showToday = (path = '/routines') => renderWithQuery(<MemoryRouter initialEntries={[path]}><Routes>
  <Route path="/routines" element={<RoutinesPage />} />
  <Route path="/welcome" element={<h1>Welcome</h1>} />
  <Route path="/routines/new" element={<h1>Editor</h1>} />
</Routes></MemoryRouter>)
const pulled = () => db.meta.put({ key: SYNC_META_KEY, cursor: 'end', lastPulledAt: 'today', lastCompletedPullAt: 'today', serverTimeOffsetMs: 0 })
it('should_redirectEmptyToday_when_aPullCompletedAndWelcomeIsNotDone', async () => {
  await pulled(); showToday(); expect(await screen.findByRole('heading', { name: 'Welcome' })).toBeInTheDocument()
})
it.each(['done', 'routine', 'session', 'no pull', 'partial pull'])('should_stayOnToday_when_%s', async (condition) => {
  if (condition !== 'no pull') await pulled()
  if (condition === 'partial pull') await db.meta.update(SYNC_META_KEY, { lastCompletedPullAt: null })
  if (condition === 'done') localStorage.setItem('reprise.welcome.done', 'true')
  const row = { id: 'existing', version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: { name: 'Existing', archived: true } }
  if (condition === 'routine') await db.routines.put(row)
  if (condition === 'session') await db.workoutSessions.put(row)
  showToday(); expect(await screen.findByRole('heading', { name: 'Today' })).toBeInTheDocument()
  expect(screen.queryByRole('heading', { name: 'Welcome' })).not.toBeInTheDocument()
})
it('should_preserveDeepLinks_when_theAccountIsEmpty', async () => {
  await pulled(); showToday('/routines/new'); expect(screen.getByRole('heading', { name: 'Editor' })).toBeInTheDocument()
})

it('should_keepTrainAvailableOfflineWithIncomingSharesAbsent', async () => {
  Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
  window.dispatchEvent(new Event('offline'))
  await db.routines.put({ id: 'r1', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Offline routine' } })
  renderPage()
  expect(await screen.findByRole('button', { name: /Offline routine/ })).toBeInTheDocument()
  expect(screen.getByRole('heading', { name: 'Today' })).toBeInTheDocument()
  expect(screen.queryByRole('region', { name: 'Shared with you' })).not.toBeInTheDocument()
  expect(request).not.toHaveBeenCalled()
})
it('should_renderIncomingSharesAboveTheRoutinesHeading', async () => {
  request.mockResolvedValue({ items: [{ id: 's1', routineName: 'Shared Push', sharedBy: { displayName: 'Alex' }, exerciseCount: 3 }] })
  await db.workoutSessions.put({ id: 'live', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { performedOn: '2026-10-14', status: 'DRAFT', exercises: [] } })
  renderPage()
  const shared = await screen.findByRole('heading', { name: 'Shared with you' })
  const live = screen.getByRole('region', { name: 'In progress' })
  expect(live.compareDocumentPosition(shared) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
  const routines = screen.getByRole('heading', { name: 'Routines' })
  expect(shared.compareDocumentPosition(routines) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
})
