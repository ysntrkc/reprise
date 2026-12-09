import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router'
import { TOUCH_MIN_CLASS } from '../components/ui/touch'
import { db } from '../db/schema'
import { setWeightUnit } from '../theme/preferences'
import ExerciseDetailPage from './ExerciseDetailPage'

const { deleteExercise, pullAfterWrite } = vi.hoisted(() => ({
  deleteExercise: vi.fn(), pullAfterWrite: vi.fn(),
}))
vi.mock('../features/exercise/writes', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../features/exercise/writes')>()),
  deleteExercise,
}))
// `pullAfterWrite` owns the write-through pull; its retry-on-mutex and record-and-swallow
// behaviour is unit-tested in `db/sync.pullAfterWrite.test.ts`. Here it is a stub.
vi.mock('../db/sync', () => ({ pullAfterWrite }))

const CATALOGUE = 'catalogue-row'
const MINE = 'my-row'
const WGER = 'wger-row'

beforeEach(async () => {
  vi.clearAllMocks()
  localStorage.clear()
  setWeightUnit('kg')
  await db.workoutSessions.clear()
  await db.places.clear()
  deleteExercise.mockResolvedValue(undefined)
  pullAfterWrite.mockResolvedValue(undefined)
  await db.exercises.clear()
  await db.exercises.bulkPut([
    { id: CATALOGUE, version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Barbell Squat', equipment: 'barbell', level: 'intermediate',
              primaryMuscles: ['quadriceps'], secondaryMuscles: ['glutes'],
              instructions: ['Set the bar.', 'Descend.'], ownerId: null } },
    { id: MINE, version: 3, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Sled Drag', equipment: 'sled', ownerId: 'user-1' } },
    { id: WGER, version: 1, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Couch Stretch', source: 'WGER', licenseCode: 'CC-BY-SA-4.0',
              sourceUrl: 'https://wger.de/exercise/2525/view/', ownerId: null } },
  ])
})

function renderAt(id: string) {
  return render(
    <MemoryRouter initialEntries={[`/exercises/${id}`]}>
      <Routes>
        <Route path="/exercises" element={<p>exercise library</p>} />
        <Route path="/exercises/:id" element={<ExerciseDetailPage />} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('ExerciseDetailPage', () => {
  it('should_showTheLoggingKind_when_theCatalogueRowIsStretching', async () => {
    // Given
    await db.exercises.put({
      id: 'stretch', version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Stretch', ownerId: null, category: 'stretching', defaultKind: 'HOLD' },
    })

    // When
    renderAt('stretch')
    await screen.findByRole('heading', { name: 'Stretch' })

    // Then
    expect(screen.getByText('Logged as').nextElementSibling).toHaveTextContent('Hold')
  })

  it('should_showTheImages_when_theRowCarriesImagePaths', async () => {
    // Given
    await db.exercises.put({
      id: 'pictured', version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Pictured Squat', ownerId: null, imagePaths: ['Barbell_Squat/0.jpg'], source: 'FREE_EXERCISE_DB' },
    })

    // When
    renderAt('pictured')

    // Then
    expect(await screen.findByAltText('Pictured Squat, position 1')).toHaveAttribute(
      'src', '/media/exercises/Barbell_Squat/0.jpg',
    )
    await userEvent.click(screen.getByRole('button', { name: 'Pictured Squat, position 1. Open full screen' }))
    const viewer = screen.getByRole('dialog', { name: 'Pictured Squat pictures' })
    expect(within(viewer).getByRole('status')).toHaveTextContent('1 / 1 · From free-exercise-db')
    await userEvent.click(within(viewer).getByRole('button', { name: 'Close' }))
    await waitFor(() => expect(viewer).not.toBeInTheDocument())
    expect(await screen.findByRole('link', { name: 'free-exercise-db' })).toHaveAttribute('href', 'https://github.com/yuhonas/free-exercise-db')
  })

  it('should_showNoImage_when_theRowHasNoImagePaths', async () => {
    // Given / When
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // Then
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })

  it('should_renderEveryStoredField_when_theRowIsMirrored', async () => {
    // given / when
    renderAt(CATALOGUE)

    // then
    expect(await screen.findByRole('heading', { name: 'Barbell Squat' })).toBeInTheDocument()
    expect(screen.getByText('Set the bar.')).toBeInTheDocument()
    expect(screen.getByText('Descend.')).toBeInTheDocument()
    expect(screen.getByText('quadriceps')).toBeInTheDocument()
    expect(screen.getByText('glutes')).toBeInTheDocument()
  })

  it('should_showFactChipsAndPairMusclesWithTheirLabels_when_theRowIsMirrored', async () => {
    // given / when: the muscle rows are hand-wired off one object, so pin label-to-value pairing.
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // then
    const facts = within(screen.getByRole('list', { name: 'Facts' }))
    expect(facts.getAllByRole('listitem').map((chip) => chip.textContent)).toEqual(['barbell', 'intermediate'])
    expect(screen.getByText('Main').nextElementSibling).toHaveTextContent('quadriceps')
    expect(screen.getByText('Also').nextElementSibling).toHaveTextContent('glutes')
  })

  it('should_tagOwnedExercisesAsMineInTheFacts_when_theRowIsOwned', async () => {
    // given / when
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })

    // then
    expect(within(screen.getByRole('list', { name: 'Facts' })).getByText('Mine')).toBeInTheDocument()
  })

  it('should_linkBackToTheLibrary_when_theDetailRenders', async () => {
    // given / when
    renderAt(CATALOGUE)

    // then
    expect(await screen.findByRole('link', { name: 'Back to exercises' })).toHaveAttribute('href', '/exercises')
  })

  it('should_offerNoEditControl_when_theRowIsFromTheCatalogue', async () => {
    // given / when: BR-05 makes catalogue rows immutable; the API answers 403. A control that is
    // always shown and sometimes refused teaches nothing about which rows are the user's.
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // then: no menu at all, so no Edit behind it either
    expect(screen.queryByRole('button', { name: 'More' })).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Edit' })).not.toBeInTheDocument()
  })

  it('should_offerAnEditControl_when_theRowIsOwnedByTheUser', async () => {
    // given / when
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'More' }))

    // then
    expect(screen.getByRole('link', { name: 'Edit' })).toHaveAttribute('href', `/exercises/${MINE}/edit`)
    expect(screen.getByRole('button', { name: 'Delete…' })).toBeInTheDocument()
  })

  it('should_sayItIsNotOnTheDevice_when_noRowIsMirrored', async () => {
    // given / when
    renderAt('absent')

    // then
    expect(await screen.findByText('This exercise is not on this device.')).toBeInTheDocument()
  })

  it('should_linkToTheProgressScreen_when_renderingAnyExercise', async () => {
    // given / when: every exercise, catalogue or own — history is history
    renderAt(CATALOGUE)

    // then
    expect(await screen.findByRole('link', { name: 'Progress' })).toHaveAttribute(
      'href',
      `/stats/${CATALOGUE}`,
    )
  })

  it('should_carryTheTouchFloor_when_theProgressLinkIsRendered', async () => {
    // given / when: Progress is available for both catalogue and user-owned exercises
    renderAt(CATALOGUE)

    // then: removing the shared touch-floor class from the link must fail this assertion
    const link = await screen.findByRole('link', { name: 'Progress' })
    for (const token of TOUCH_MIN_CLASS.split(' ')) {
      expect(link).toHaveClass(token)
    }
  })

  it('should_showLoadingRatherThanNotFound_when_theReadHasNotResolvedYet', () => {
    // given / when: useMirroredExercise returns undefined on the first render, which is a
    // different state from a resolved null (no such row on this device) — collapsing the two
    // would show "not found" during every load. The not-found test uses findByText, which
    // waits for resolution, so it cannot catch the collapse; this one asserts synchronously.
    renderAt('absent')

    // then: asserted before the IndexedDB read can resolve.
    expect(screen.getByText('Loading…')).toBeInTheDocument()
    expect(screen.queryByText('This exercise is not on this device.')).not.toBeInTheDocument()
  })

  it('should_renderAttributionOfflineWithoutAuthor_when_theRowIsFromWger', async () => {
    // given / when: reads only Dexie; no fetch mocked
    renderAt(WGER)

    // then
    const link = await screen.findByRole('link', { name: 'wger.de' })
    expect(link).toHaveAttribute('href', 'https://wger.de/exercise/2525/view/')
    expect(screen.getByText('Formatting converted to plain text.')).toBeInTheDocument()
    expect(screen.queryByText(/^By /)).not.toBeInTheDocument()
  })

  it('should_showNoAttribution_when_theCatalogueRowHasNoSource', async () => {
    // given / when
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // then
    expect(screen.queryByText('Formatting converted to plain text.')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'wger.de' })).not.toBeInTheDocument()
  })
})

describe('ExerciseDetailPage delete', () => {
  it('should_offerNoDeleteControl_when_theRowIsFromTheCatalogue', async () => {
    // given / when: BR-05 again — a catalogue row is immutable, and the API answers 403.
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // then
    expect(screen.queryByRole('button', { name: 'Delete…' })).not.toBeInTheDocument()
  })

  it('should_notDelete_when_theConfirmationIsNotGiven', async () => {
    // given
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })

    // when
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))

    // then: the first press asks, it does not act.
    expect(deleteExercise).not.toHaveBeenCalled()
    expect(screen.getByText('Delete this exercise? This cannot be undone.')).toBeInTheDocument()
  })

  it('should_deleteWithTheMirroredVersion_when_theConfirmationIsGiven', async () => {
    // given
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // then: the version comes off the mirrored row (seeded 3), not a hardcoded literal.
    expect(deleteExercise).toHaveBeenCalledWith(expect.anything(), MINE, 3)
    expect(pullAfterWrite).toHaveBeenCalled()
  })

  it('should_surfaceTheFailureAndNotPull_when_theDeleteIsRejected', async () => {
    // given: the delete is refused, so the catch path must both show it and skip the pull.
    deleteExercise.mockRejectedValue(new Error('That exercise is still in use'))
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // then: never swallowed, and a failed delete fires no sync.
    expect(await screen.findByRole('alert')).toHaveTextContent('That exercise is still in use')
    expect(pullAfterWrite).not.toHaveBeenCalled()
  })

  it('should_returnToTheLibrary_when_theDeleteSucceeds', async () => {
    // given: stranding the user on the detail of a row that no longer exists is its own bug.
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // then
    expect(await screen.findByText('exercise library')).toBeInTheDocument()
  })

  it('should_returnToTheLibraryNotShowAnError_when_theDeleteSucceedsButTheFollowUpPullFails', async () => {
    // given: the DELETE reached the server, then the follow-up pull rejected. Reporting that as a
    // failed delete strands the user on a row that is already gone, and a retry sends a
    // now-consumed version for a spurious 404. (`pullAfterWrite` does not reject; the route guards
    // it regardless so a regression there could not resurface this.)
    pullAfterWrite.mockRejectedValue(new Error('Failed to fetch'))
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // then: navigated away, no error box
    expect(await screen.findByText('exercise library')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_notFireASecondDelete_when_yesDeleteIsClickedWhileInFlight', async () => {
    // given: the first delete has not resolved yet
    let release = () => {}
    deleteExercise.mockReturnValue(new Promise<void>((resolve) => { release = () => resolve(undefined) }))
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // when: an impatient second press before the first request comes back
    await userEvent.click(screen.getByRole('button', { name: 'Yes, delete' }))

    // then: a destructive, irreversible action fires exactly once
    expect(deleteExercise).toHaveBeenCalledTimes(1)
    release()
  })

  it('should_dismissTheConfirmation_when_cancelIsPressed', async () => {
    // given: backing out of a destructive, irreversible action must always be possible.
    renderAt(MINE)
    await screen.findByRole('heading', { name: 'Sled Drag' })
    await userEvent.click(screen.getByRole('button', { name: 'More' }))
    await userEvent.click(screen.getByRole('button', { name: 'Delete…' }))
    expect(screen.getByText('Delete this exercise? This cannot be undone.')).toBeInTheDocument()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Cancel' }))

    // then
    expect(
      screen.queryByText('Delete this exercise? This cannot be undone.'),
    ).not.toBeInTheDocument()
    expect(deleteExercise).not.toHaveBeenCalled()
  })
})

describe('ExerciseDetailPage your last time', () => {
  const sessionRow = (id: string, performedOn: string, status: string, sets: object[]) => ({
    id, version: 1, updatedAt: '2026-10-01T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
    data: {
      performedOn, status, placeId: 'gym', routineId: null,
      exercises: [{ id: `${id}-e`, exerciseId: CATALOGUE, orderIndex: 0, kind: 'STRENGTH', bodyweight: false, sets }],
    },
  })
  const set = (setIndex: number, weightKg: number | null, reps: number) => ({
    id: `s${setIndex}`, setIndex, setType: 'WORKING', reps, weightKg, perSide: false, completed: true,
  })

  beforeEach(async () => {
    await db.places.put({ id: 'gym', version: 1, updatedAt: '2026-10-01T10:00:00Z', deletedAt: null, clientUpdatedAt: null, data: { name: 'Iron Vault' } })
  })

  it('should_showDatePlaceAndEachDoneSet_when_theExerciseWasDoneBefore', async () => {
    // given
    await db.workoutSessions.bulkPut([
      sessionRow('old', '2026-09-01', 'COMPLETED', [set(0, 20, 12)]),
      sessionRow('new', '2026-10-06', 'COMPLETED', [set(0, 30, 10), set(1, 30, 9)]),
    ])

    // when
    renderAt(CATALOGUE)

    // then
    const section = await screen.findByRole('region', { name: 'Your last time' })
    expect(section).toHaveTextContent('Tue 6 Oct')
    expect(section).toHaveTextContent('Iron Vault')
    expect(section).toHaveTextContent('30 kg × 10 · 30 kg × 9')
  })

  it('should_showWeightsInPounds_when_theUserPrefersPounds', async () => {
    // given
    setWeightUnit('lb')
    await db.workoutSessions.put(sessionRow('new', '2026-10-06', 'COMPLETED', [set(0, 60, 8)]))

    // when
    renderAt(CATALOGUE)

    // then
    expect(await screen.findByRole('region', { name: 'Your last time' })).toHaveTextContent('132.3 lb × 8')
  })

  it('should_showBodyweightRepsWithoutAWeight_when_theSetCarriesNoLoad', async () => {
    // given
    await db.workoutSessions.put(sessionRow('new', '2026-10-06', 'COMPLETED', [set(0, null, 15)]))

    // when
    renderAt(CATALOGUE)

    // then
    expect(await screen.findByRole('region', { name: 'Your last time' })).toHaveTextContent('BW × 15')
  })

  it('should_omitTheSection_when_theExerciseWasNeverCompleted', async () => {
    // given: a draft does not count as a last time
    await db.workoutSessions.put(sessionRow('draft', '2026-10-06', 'DRAFT', [set(0, 30, 10)]))

    // when
    renderAt(CATALOGUE)
    await screen.findByRole('heading', { name: 'Barbell Squat' })

    // then
    expect(screen.queryByRole('region', { name: 'Your last time' })).not.toBeInTheDocument()
  })
})
