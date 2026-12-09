import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render as rtlRender, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import type { ReactElement } from 'react'
import { MemoryRouter } from 'react-router'
import { db } from '../db/schema'
import { archivePlace, createPlace, unarchivePlace } from '../features/place/writes'
import PlacesPage from './PlacesPage'

// The learned panels (Task 14) render a router `Link` (Edit/Describe) on every row regardless of
// a place's mode, which needs a router host — matching the same correction Task 11 made for
// `SetRow.test.tsx` and `ExerciseCard.test.tsx`. Shadowing `render` here means none of the
// existing call sites below have to change.
//
// This `render` is DELIBERATELY not `@testing-library/react`'s own — it is `rtlRender` wrapped in
// a `MemoryRouter`. Do not "simplify" the import back to `{ render } from '@testing-library/react'`
// — every `render(<PlacesPage />)` call below would silently lose its router host again, and
// `<Link>` throws outside one, so the failure would be loud (good) but the fix would look like a
// revert of this comment's own reasoning if the reasoning isn't here to read.
function render(ui: ReactElement): ReturnType<typeof rtlRender> {
  return rtlRender(<MemoryRouter>{ui}</MemoryRouter>)
}

// The real implementations serve every test by default; individual tests assert the binding
// between a control and the write it is supposed to call — a button with no onClick still
// receives a click, so asserting the click alone would pass with the handler missing.
vi.mock('../features/place/writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/place/writes')>()
  return {
    ...actual,
    createPlace: vi.fn(actual.createPlace),
    archivePlace: vi.fn(actual.archivePlace),
    unarchivePlace: vi.fn(actual.unarchivePlace),
  }
})

const NOW = '2026-09-08T10:00:00Z'

async function seedPlace(overrides: {
  id: string
  name: string
  archived: boolean
  version?: number
  /** Absent means INFERRED, matching `usePlaces`' own default for a row with no key at all. */
  mode?: 'INFERRED' | 'DESCRIBED'
  equipment?: object[]
}): Promise<void> {
  await db.places.put({
    id: overrides.id,
    version: overrides.version ?? 0,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: NOW,
    data: {
      name: overrides.name,
      archived: overrides.archived,
      ...(overrides.mode === undefined ? {} : { mode: overrides.mode }),
      equipment: overrides.equipment,
    },
  })
}

/** Task 14's fixture helpers — local per R4, not imported from anywhere. */
async function seedExercise(overrides: { id: string; equipment: string }): Promise<void> {
  await db.exercises.put({
    id: overrides.id,
    version: 0,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: overrides.id, equipment: overrides.equipment },
  })
}

async function seedSession(overrides: {
  id: string
  placeId: string
  exerciseId: string
  weightKg: number
}): Promise<void> {
  await db.workoutSessions.put({
    id: overrides.id,
    version: 0,
    updatedAt: NOW,
    deletedAt: null,
    clientUpdatedAt: NOW,
    data: {
      placeId: overrides.placeId,
      exercises: [{ exerciseId: overrides.exerciseId, sets: [{ weightKg: overrides.weightKg }] }],
    },
  })
}

beforeEach(async () => {
  await db.places.clear()
  await db.outbox.clear()
  // New to this file (Task 14): the learned panels read both tables, so a row left behind by one
  // test would leak into the next test's render.
  await db.workoutSessions.clear()
  await db.exercises.clear()
  vi.clearAllMocks()
})

describe('PlacesPage', () => {
  // RULING 1's tightened version of the plan's Step 1 test: an archived place is no longer
  // asserted absent from the document — it is in the document, inside the collapsed section — the
  // assertion narrows to "not in the active list".
  it('should_listActivePlacesAndKeepArchivedInTheCollapsedSection_when_theScreenLoads', async () => {
    // given: two live places and one archived
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })
    await seedPlace({ id: 'p2', name: 'Home', archived: false })
    await seedPlace({ id: 'p3', name: 'Old Gym', archived: true })

    // when
    render(<PlacesPage />)

    // then: both active places render with an Archive control
    expect(await screen.findByText('Iron Vault')).toBeInTheDocument()
    expect(screen.getByText('Home')).toBeInTheDocument()
    // exact: 'Archive' is also a substring of the archived row's own 'Unarchive Old Gym' label
    expect(screen.queryByRole('button', { name: 'Archive Old Gym' })).not.toBeInTheDocument()

    // then: the archived place is not in the active list, but it IS in the document — the
    // <details> disclosure keeps its content mounted while collapsed, which is what makes
    // `should_callUnarchiveWithThePlaceId...` below able to open it and find the control
    expect(screen.getByText('Old Gym')).toBeInTheDocument()
    expect(screen.getByText('Archived (1)').closest('details')).not.toHaveAttribute('open')
  })

  it('should_notShowTheArchivedToggle_when_thereAreNoArchivedPlaces', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false })

    // when
    render(<PlacesPage />)

    // then
    await screen.findByText('Iron Vault')
    expect(screen.queryByText(/^Archived/)).not.toBeInTheDocument()
  })

  it('should_callArchiveWithThePlaceId_when_theArchiveControlIsPressed', async () => {
    // given
    await seedPlace({ id: 'p1', name: 'Iron Vault', archived: false, version: 3 })
    render(<PlacesPage />)

    // when
    await userEvent.click(await screen.findByRole('button', { name: /archive iron vault/i }))

    // then: assert the binding, not the control's own behaviour — the vacuous shape sub-project 7
    // found seven of.
    await waitFor(() => expect(archivePlace).toHaveBeenCalledWith(db, 'p1', expect.any(String), 3))
  })

  it('should_callUnarchiveWithThePlaceId_when_theUnarchiveControlIsPressed', async () => {
    // given: RULING 1 — un-archiving reaches the row the server has always accepted it against
    await seedPlace({ id: 'p3', name: 'Old Gym', archived: true, version: 5 })
    render(<PlacesPage />)

    // when: expand the collapsed section, then press Unarchive
    await userEvent.click(await screen.findByText('Archived (1)'))
    await userEvent.click(await screen.findByRole('button', { name: /bring back old gym/i }))

    // then: the same binding discipline as the Archive control above
    await waitFor(() => expect(unarchivePlace).toHaveBeenCalledWith(db, 'p3', expect.any(String), 5))
  })

  it('should_createAPlace_when_theFormIsSubmitted', async () => {
    // given: the live query resolves asynchronously even against an empty table, so the screen
    // renders its loading Skeleton for at least one tick — the form is not there to query yet
    render(<PlacesPage />)
    const nameField = await screen.findByLabelText('Add a place')

    // when
    await userEvent.type(nameField, 'Iron Vault')
    await userEvent.click(screen.getByRole('button', { name: /^add/i }))

    // then
    await waitFor(() => expect(createPlace).toHaveBeenCalledWith(db, 'Iron Vault', expect.any(String)))
  })

  it('should_refuseABlankName_when_theFormIsSubmitted', async () => {
    // given
    render(<PlacesPage />)
    await screen.findByLabelText('Add a place')

    // when
    await userEvent.click(screen.getByRole('button', { name: /^add/i }))

    // then
    expect(createPlace).not.toHaveBeenCalled()
  })

  it('should_boundTheNameFieldAtSixtyCharacters_when_theFormIsRendered', async () => {
    // Step 6: CreatePlaceRequest is @NotBlank @Size(max = 60), and a violation is MALFORMED —
    // permanent, so it dead-letters rather than retrying. A 61-character name typed offline would
    // be unrecoverable through the queue without this bound.
    render(<PlacesPage />)

    expect(await screen.findByLabelText('Add a place')).toHaveAttribute('maxLength', '60')
  })

  it('should_warnAboutADuplicateName_when_theNameAlreadyExists', async () => {
    // given: the database deliberately does not refuse a duplicate — a unique index would turn an
    // offline collision into a dead-lettered push. The warning lives here instead, and it warns
    // rather than blocks: the user may genuinely have two gyms called Gym.
    await seedPlace({ id: 'p1', name: 'Gym', archived: false })
    render(<PlacesPage />)
    await screen.findByText('Gym')

    // when
    await userEvent.type(screen.getByLabelText('Add a place'), 'Gym')

    // then
    expect(await screen.findByText(/already have a place named/i)).toBeInTheDocument()
  })

  it('should_notBlockCreating_when_theNameIsADuplicate', async () => {
    // given: a warning, never a block — V16's own comment is the authority
    await seedPlace({ id: 'p1', name: 'Gym', archived: false })
    render(<PlacesPage />)
    await screen.findByText('Gym')

    // when
    await userEvent.type(screen.getByLabelText('Add a place'), 'Gym')
    await screen.findByText(/already have a place named/i)
    await userEvent.click(screen.getByRole('button', { name: /^add/i }))

    // then
    await waitFor(() => expect(createPlace).toHaveBeenCalledWith(db, 'Gym', expect.any(String)))
  })

  // Task 14: the learned panels — what each place has taught the app off `summariseByKind`.
  it('should_showWhatItLearned_when_aPlaceHasNeverBeenDescribed', async () => {
    // given: screen 08's Iron Vault row — trained on dumbbells across 31 sessions, never described.
    // 30 sessions at 10 kg and 1 at 12 kg give a smallest jump of 2 kg (R29: derived from the seed,
    // not hardcoded).
    await seedPlace({ id: 'iron-vault', name: 'Iron Vault', archived: false })
    await seedExercise({ id: 'ex-curl', equipment: 'dumbbell' })
    for (let i = 0; i < 30; i += 1) {
      await seedSession({ id: `s${i}`, placeId: 'iron-vault', exerciseId: 'ex-curl', weightKg: 10 })
    }
    await seedSession({ id: 's30', placeId: 'iron-vault', exerciseId: 'ex-curl', weightKg: 12 })

    // when
    render(<PlacesPage />)

    // then
    expect(await screen.findByText('Learned')).toBeInTheDocument()
    expect(screen.getByText(/2 kg dumbbell jumps/i)).toBeInTheDocument()
    expect(screen.getByText(/Learned from/)).toHaveTextContent('Learned from 31 sessions')
  })

  it('should_nameTheAbsence_when_aKindWasNeverTrainedHere', async () => {
    // given: screen 08's Hotel gym row — no session here has ever touched a barbell
    await seedPlace({ id: 'hotel-gym', name: 'Hotel Gym', archived: false })

    // when
    render(<PlacesPage />)

    // then: "no barbell seen" — summariseByKind's explicit-absence shape
    expect(await screen.findByText(/no barbell seen/i)).toBeInTheDocument()
  })

  it('should_offerEditAndShowTheDescription_when_aPlaceIsDescribed', async () => {
    // given: Task 13's rack editor already flipped this place's mode to DESCRIBED
    await seedPlace({ id: 'fit-club', name: 'Fit Club', archived: false, mode: 'DESCRIBED',
      equipment: [{ kind: 'BARBELL', mode: 'COUNT', baseKg: 20, implementCount: 1,
        plates: [{ sizeKg: 2.5, count: 2 }] }],
    })

    // when
    render(<PlacesPage />)

    // then
    expect(await screen.findByText('Barbell')).toBeInTheDocument()
    expect(screen.getByText(/20 kg bar · 1 plate size/)).toBeInTheDocument()
    expect(screen.getByText('2 weights')).toBeInTheDocument()
    expect(screen.getByText('Described')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /edit/i })).toBeInTheDocument()
  })

  // Fix round 1, item 2: `summariseByKind` has no session floor (summary.ts's own javadoc), so a
  // kind's very first-ever session already reaches this branch — `smallestJumpKg: null` with
  // `rangeKg: [w, w]`. A single observed weight is not a degenerate range.
  it('should_showASingleWeight_when_onlyOneWeightHasEverBeenLoggedForAKind', async () => {
    // given: exactly one dumbbell session, ever, at this place
    await seedPlace({ id: 'single-weight-gym', name: 'Single Weight Gym', archived: false })
    await seedExercise({ id: 'ex-only', equipment: 'dumbbell' })
    await seedSession({ id: 's0', placeId: 'single-weight-gym', exerciseId: 'ex-only', weightKg: 10 })

    // when
    render(<PlacesPage />)

    // then: "10 kg dumbbells", never a degenerate "10 – 10 kg dumbbells" range
    expect(await screen.findByText(/10 kg dumbbell/i)).toBeInTheDocument()
    expect(screen.queryByText(/10 – 10/)).not.toBeInTheDocument()
  })

  // Fix round 1, item 3: the earlier version of this test seeded exactly one place, so
  // `getByRole('link', { name: /edit/i })` could not throw on multiplicity and never proved the
  // label actually depends on `place.mode` — an implementation that labelled every link "Edit"
  // would have passed it too. Two places, two distinct labels.
  it('should_labelTheLinkDifferently_when_onePlaceIsDescribedAndAnotherIsNot', async () => {
    // given: one described, one never described
    await seedPlace({ id: 'fit-club', name: 'Fit Club', archived: false, mode: 'DESCRIBED' })
    await seedPlace({ id: 'iron-vault', name: 'Iron Vault', archived: false })

    // when
    render(<PlacesPage />)

    // then: both labels exist, and each is exactly one link — not two of the same word
    expect(await screen.findByRole('link', { name: 'Edit equipment at Fit Club' })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Describe equipment at Iron Vault' })).toBeInTheDocument()
  })

  it('should_linkTheWholeRowAndKeepArchiveOutside_when_aPlaceIsActive', async () => {
    await seedPlace({ id: 'gym', name: 'Gym', archived: false })
    render(<PlacesPage />)
    const link = await screen.findByRole('link', { name: 'Describe equipment at Gym' })
    expect(link).toHaveAttribute('href', '/settings/places/gym/equipment')
    expect(link).toContainElement(screen.getByText('Gym'))
    expect(link).toContainElement(screen.getByText('Learned'))
    expect(link).toContainElement(screen.getByText('No barbell seen'))
    expect(link).not.toContainElement(screen.getByRole('button', { name: 'Archive Gym' }))
  })

  it.each(['DESCRIBED', 'INFERRED'] as const)('should_keepAnEquipmentLink_when_anArchivedPlaceIs%s', async (mode) => {
    await seedPlace({ id: 'old-gym', name: 'Old Gym', archived: true, mode })
    render(<PlacesPage />)
    await userEvent.click(await screen.findByText('Archived (1)'))
    expect(screen.getByRole('link', { name: `${mode === 'DESCRIBED' ? 'Edit' : 'Describe'} equipment at Old Gym` }))
      .toHaveAttribute('href', '/settings/places/old-gym/equipment')
  })

  it('should_updateAndResetTheCounter_when_aPlaceIsAdded', async () => {
    render(<PlacesPage />)
    const input = await screen.findByLabelText('Add a place')
    expect(screen.getByText('0 / 60')).toBeInTheDocument()
    await userEvent.type(input, 'Gym')
    expect(screen.getByText('3 / 60')).toBeInTheDocument()
    expect(document.querySelectorAll('button[data-variant="primary"]')).toHaveLength(1)
    await userEvent.click(screen.getByRole('button', { name: 'Add place' }))
    await waitFor(() => expect(input).toHaveValue(''))
    expect(screen.getByText('0 / 60')).toBeInTheDocument()
  })

  it.each([
    ['archive', archivePlace, false, 'Archive', 'Could not archive Gym. Try again.'],
    ['unarchive', unarchivePlace, true, 'Bring back', 'Could not unarchive Gym. Try again.'],
  ] as const)('should_showTheError_when_%sFails', async (_action, write, archived, label, message) => {
    vi.mocked(write).mockRejectedValueOnce(new Error('write failed'))
    await seedPlace({ id: 'gym', name: 'Gym', archived })
    render(<PlacesPage />)
    if (archived) await userEvent.click(await screen.findByText('Archived (1)'))
    await userEvent.click(await screen.findByRole('button', { name: `${label} Gym` }))
    expect(await screen.findByRole('alert')).toHaveTextContent(message)
  })

  it('should_keepTheNameAndShowTheError_when_creationFails', async () => {
    vi.mocked(createPlace).mockRejectedValueOnce(new Error('write failed'))
    render(<PlacesPage />)
    const input = await screen.findByLabelText('Add a place')
    await userEvent.type(input, 'Gym')
    await userEvent.click(screen.getByRole('button', { name: 'Add place' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not add the place. Try again.')
    expect(input).toHaveValue('Gym')
  })


  it('should_showTheSkeletonThenTheEmptyState_when_placesAreLoading', async () => {
    render(<PlacesPage />)
    expect(screen.getByRole('status', { name: 'Loading places' })).toBeInTheDocument()
    expect(await screen.findByText('No places yet.')).toBeInTheDocument()
    expect(screen.queryByRole('status', { name: 'Loading places' })).not.toBeInTheDocument()
  })

})
