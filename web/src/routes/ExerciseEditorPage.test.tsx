import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useLiveQuery } from 'dexie-react-hooks'
import { MemoryRouter, Route, Routes } from 'react-router'
import { db } from '../db/schema'
import ExerciseEditorPage from './ExerciseEditorPage'

/** A second live-query subscriber, so a test can wait for the mirror re-emit to actually land. */
function MirrorProbe({ id }: { id: string }) {
  const row = useLiveQuery(() => db.exercises.get(id), [id])
  return <span>mirror:{row?.version ?? '?'}</span>
}

const { createExercise, updateExercise, pullAfterWrite } = vi.hoisted(() => ({
  createExercise: vi.fn(), updateExercise: vi.fn(), pullAfterWrite: vi.fn(),
}))

vi.mock('../features/exercise/writes', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../features/exercise/writes')>()),
  createExercise, updateExercise,
}))
// `pullAfterWrite` owns the write-through pull (retry past an in-flight poll, record-and-swallow a
// failed pull). Its own behaviour is unit-tested in `db/sync.pullAfterWrite.test.ts`; here it is a
// stub, and these tests assert only how the route drives it.
vi.mock('../db/sync', () => ({ pullAfterWrite }))

beforeEach(async () => {
  vi.clearAllMocks()
  createExercise.mockResolvedValue('new-id')
  updateExercise.mockResolvedValue(undefined)
  pullAfterWrite.mockResolvedValue(undefined)
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
  window.dispatchEvent(new Event('online'))
  await db.exercises.clear()
  await db.exercises.put({
    id: 'mine', version: 5, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
    data: { name: 'Sled Drag', equipment: 'sled', ownerId: 'user-1' },
  })
})

afterEach(() => { vi.restoreAllMocks() })

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/exercises" element={<p>exercise library</p>} />
        <Route path="/exercises/new" element={<ExerciseEditorPage />} />
        <Route path="/exercises/:id/edit" element={<ExerciseEditorPage />} />
        <Route path="/exercises/:id" element={<p>detail</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

describe('ExerciseEditorPage', () => {
  it('should_sendStrengthByDefault_when_creatingANewExercise', async () => {
    // Given
    renderAt('/exercises/new')
    expect(screen.getByRole('button', { name: 'Strength' })).toHaveAttribute('aria-pressed', 'true')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // Then
    expect(createExercise).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ defaultKind: 'STRENGTH' }))
  })

  it('should_showAndSendHold_when_editingAHoldExercise', async () => {
    // Given
    await db.exercises.put({
      id: 'hold', version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Stretch', ownerId: 'user-1', defaultKind: 'HOLD' },
    })
    renderAt('/exercises/hold/edit')
    await screen.findByDisplayValue('Stretch')
    expect(screen.getByRole('button', { name: 'Hold' })).toHaveAttribute('aria-pressed', 'true')

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // Then
    expect(updateExercise).toHaveBeenCalledWith(expect.anything(), 'hold', expect.objectContaining({ defaultKind: 'HOLD' }), 2)
  })

  it('should_sendTheChosenKind_when_theUserChangesTheSwitch', async () => {
    // Given
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Run')

    // When
    await userEvent.click(screen.getByRole('button', { name: 'Cardio' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // Then
    expect(createExercise).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ defaultKind: 'CARDIO' }))
  })

  it('should_createTheExercise_when_theFormIsSubmitted', async () => {
    // given
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(createExercise).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ name: 'Sled Drag' }))
  })

  it('should_triggerAPull_when_theWriteSucceeds', async () => {
    // given: the mirror is stale until the next pull, and the read path is useLiveQuery over it.
    // Waiting for the 60-second poll means a user who just pressed save presses it again.
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(pullAfterWrite).toHaveBeenCalled()
  })

  it('should_notTriggerAPull_when_theWriteIsRejected', async () => {
    // given: the pull must happen only after a successful write, never in a finally — otherwise
    // a needless sync fires after every failed save.
    createExercise.mockRejectedValue(new Error('Name is already yours'))
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await screen.findByRole('alert')

    // then
    expect(pullAfterWrite).not.toHaveBeenCalled()
  })

  it('should_returnToTheLibraryNotStrandTheUserOnTheForm_when_theWriteSucceedsButTheFollowUpPullFails', async () => {
    // given: the write reached the server, then the follow-up pull rejected. Reporting that as the
    // write's failure leaves the user on a form whose next Save mints a fresh UUIDv7 and creates a
    // SECOND exercise. (`pullAfterWrite` is contractually non-rejecting; the route guards it anyway
    // so a regression there can never resurface this.)
    pullAfterWrite.mockRejectedValue(new Error('Failed to fetch'))
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then: navigated away, and the write's error box never appeared
    expect(await screen.findByText('exercise library')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_populateTheFormFromTheMirror_when_editing', async () => {
    // given / when
    renderAt('/exercises/mine/edit')

    // then
    expect(await screen.findByDisplayValue('Sled Drag')).toBeInTheDocument()
    expect(screen.getByDisplayValue('sled')).toBeInTheDocument()
  })

  it('should_sendTheMirroredVersionAsIfMatch_when_editing', async () => {
    // given
    renderAt('/exercises/mine/edit')
    await screen.findByDisplayValue('Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then: the version comes off the mirrored row, which is the only place the client has one.
    expect(updateExercise).toHaveBeenCalledWith(expect.anything(), 'mine', expect.anything(), 5)
  })

  it('should_preserveACommaInsideAnInstructionStep_when_theInstructionsFieldIsEdited', async () => {
    // given: instructions used to round-trip through a comma split/join, so an existing step
    // "Keeping your back straight, lower the bar." was torn apart the moment the field was
    // touched. Instructions are now newline-separated in a textarea; commas are just prose.
    await db.exercises.put({
      id: 'commas', version: 4, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: {
        name: 'Deadlift', ownerId: 'user-1',
        instructions: ['Keeping your back straight, lower the bar.'],
      },
    })
    renderAt('/exercises/commas/edit')
    await screen.findByDisplayValue('Deadlift')

    // when: add a second step on its own line, then save
    const field = screen.getByLabelText('Instructions')
    await userEvent.click(field)
    await userEvent.type(field, '{Enter}Stand tall.')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then: the comma in the first step survives; the two steps are two
    expect(updateExercise).toHaveBeenCalledWith(
      expect.anything(),
      'commas',
      expect.objectContaining({
        instructions: ['Keeping your back straight, lower the bar.', 'Stand tall.'],
      }),
      4,
    )
  })

  it('should_splitMuscleListsOnCommas_when_theFieldIsEdited', async () => {
    // given: muscle names are short tokens that never contain a comma, so this field keeps the comma
    // split that the instructions field gave up. An earlier version of this test seeded two muscles
    // and saved without typing, which exercised neither separator — `fromList` then `toList` returns
    // the same array whether it splits on a comma or a newline, so the test passed with the helpers
    // switched to '\n' and pinned nothing. Typing the separator is what makes it discriminate.
    await db.exercises.put({
      id: 'muscles', version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Row', ownerId: 'user-1', primaryMuscles: [] },
    })
    renderAt('/exercises/muscles/edit')
    await screen.findByDisplayValue('Row')

    // when: one field, one comma, two muscles
    await userEvent.type(screen.getByLabelText('Primary muscles'), 'lats, middle back')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(updateExercise).toHaveBeenCalledWith(
      expect.anything(),
      'muscles',
      expect.objectContaining({ primaryMuscles: ['lats', 'middle back'] }),
      2,
    )
  })

  it('should_disableSaveAndExplain_when_theDeviceIsOffline', () => {
    // given: disabled and explained, never hidden — a hidden control reads as a missing feature.
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))

    // when
    renderAt('/exercises/new')

    // then
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled()
    expect(screen.getByText(/needs a connection/i)).toBeInTheDocument()
    expect(screen.getByText(/log it by name/i)).toBeInTheDocument()
  })

  it('should_reEnableSave_when_theDeviceComesBackOnline', async () => {
    // given: offline at mount, with a name present so the connection is the only thing gating Save
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled()

    // when: the connection returns and the window fires the event the page subscribes to
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true)
    act(() => { window.dispatchEvent(new Event('online')) })

    // then
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled()
  })

  it('should_showTheServerRefusal_when_theWriteIsRejected', async () => {
    // given
    createExercise.mockRejectedValue(new Error('Name is already yours'))
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then: never swallowed.
    expect(await screen.findByRole('alert')).toHaveTextContent('Name is already yours')
  })

  it('should_returnToTheLibrary_when_theCreateSucceeds', async () => {
    // given: stranding the user on the form after a save is its own bug
    renderAt('/exercises/new')
    await userEvent.type(screen.getByLabelText('Name'), 'Sled Drag')

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then
    expect(await screen.findByText('exercise library')).toBeInTheDocument()
  })

  it('should_keepInProgressEdits_when_aBackgroundPullReEmitsTheRow', async () => {
    // given: the form is populated and the user is midway through a rename
    render(
      <MemoryRouter initialEntries={['/exercises/mine/edit']}>
        <MirrorProbe id="mine" />
        <Routes>
          <Route path="/exercises/:id/edit" element={<ExerciseEditorPage />} />
        </Routes>
      </MemoryRouter>,
    )
    const nameField = await screen.findByDisplayValue('Sled Drag')
    await userEvent.clear(nameField)
    await userEvent.type(nameField, 'Sled Push')

    // when: the 60-second sync loop pulls a newer copy of the same row
    await act(async () => {
      await db.exercises.put({
        id: 'mine', version: 6, updatedAt: '2026-08-28T11:00:00Z', deletedAt: null,
        clientUpdatedAt: null, data: { name: 'Pulled Name', equipment: 'sled', ownerId: 'user-1' },
      })
    })
    await screen.findByText('mirror:6') // the live query has re-emitted

    // then: the populate step ran exactly once, so the in-progress edit is intact
    expect(screen.getByLabelText('Name')).toHaveValue('Sled Push')
  })

  it('should_sendTheVersionTheFormWasFilledFrom_when_aPullMovedTheRowMidEdit', async () => {
    // given
    render(
      <MemoryRouter initialEntries={['/exercises/mine/edit']}>
        <MirrorProbe id="mine" />
        <Routes>
          <Route path="/exercises/:id/edit" element={<ExerciseEditorPage />} />
          <Route path="/exercises" element={<p>exercise library</p>} />
        </Routes>
      </MemoryRouter>,
    )
    await screen.findByDisplayValue('Sled Drag')

    // when: a pull advances the mirrored row past what the form was populated from
    await act(async () => {
      await db.exercises.put({
        id: 'mine', version: 6, updatedAt: '2026-08-28T11:00:00Z', deletedAt: null,
        clientUpdatedAt: null, data: { name: 'Pulled Name', equipment: 'sled', ownerId: 'user-1' },
      })
    })
    await screen.findByText('mirror:6')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    // then: If-Match carries 5 — the version the user actually edited against — so the server can
    // raise the 409 Key Decision 2 requires, rather than silently accepting the overwrite.
    expect(updateExercise).toHaveBeenCalledWith(expect.anything(), 'mine', expect.anything(), 5)
  })

  it('should_refuseToEditACatalogueRowAndSayWhy_when_theRowHasNoOwner', async () => {
    // given: BR-05 — catalogue rows are immutable and the server answers 403. A deep link to
    // /exercises/<catalogue-id>/edit (bookmark, back button, typed URL) must not render a savable
    // form: spec §3.3 rules out a control that is always shown and sometimes refused.
    await db.exercises.put({
      id: 'cat', version: 2, updatedAt: '2026-08-28T10:00:00Z', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Barbell Squat', equipment: 'barbell', ownerId: null },
    })

    // when
    renderAt('/exercises/cat/edit')

    // then: the reason is on screen, and there is no editable form
    expect(await screen.findByText(/catalogue exercise/i)).toBeInTheDocument()
    expect(screen.queryByLabelText('Name')).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument()
  })

  it('should_sayNotOnThisDevice_when_editingARowTheMirrorLacks', async () => {
    // given / when: the edit route for an id this device never pulled
    renderAt('/exercises/absent/edit')

    // then: a real not-found state, not a blank form that only fails at Save
    expect(await screen.findByText(/not on this device/i)).toBeInTheDocument()
    expect(screen.queryByLabelText('Name')).not.toBeInTheDocument()
  })
})

it('should_offerKindBesideNameWithTheCommaHintAndFooter_when_creating', async () => {
  renderAt('/exercises/new')
  const kinds = screen.getByRole('group', { name: 'Kind' })
  expect(kinds).toHaveTextContent('StrengthCardioHold')
  expect(screen.getByRole('button', { name: 'Strength' })).toHaveAttribute('aria-pressed', 'true')
  await userEvent.click(screen.getByRole('button', { name: 'Cardio' }))
  expect(screen.getByRole('button', { name: 'Cardio' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getByLabelText('Primary muscles')).toHaveAccessibleDescription('Separate with commas.')
  const save = screen.getByRole('button', { name: 'Save' })
  expect(save).toHaveClass('min-h-14')
  expect(save.closest('footer')).toHaveClass('fixed', 'bottom-0')
})


it.each(['Cancel', 'Back to exercises'])('should_replaceTheEditEntryWithDetail_when_%sClosesTheEditor', async (control) => {
  const { useNavigate } = await import('react-router')
  function HistoryProbe() {
    const navigate = useNavigate()
    return <><p>detail destination</p><button onClick={() => void navigate(-1)}>Go back</button></>
  }
  render(<MemoryRouter initialEntries={['/exercises', '/exercises/mine/edit']} initialIndex={1}>
    <Routes>
      <Route path='/exercises' element={<p>library destination</p>} />
      <Route path='/exercises/:id/edit' element={<ExerciseEditorPage />} />
      <Route path='/exercises/:id' element={<HistoryProbe />} />
    </Routes>
  </MemoryRouter>)
  await screen.findByDisplayValue('Sled Drag')
  const user = userEvent.setup()
  await user.click(screen.getByRole(control === 'Cancel' ? 'button' : 'link', { name: control }))
  await screen.findByText('detail destination')
  await user.click(screen.getByRole('button', { name: 'Go back' }))
  expect(await screen.findByText('library destination')).toBeInTheDocument()
})
