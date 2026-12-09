import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { db, type MirroredRow } from '../db/schema'
import { writeRoutineDraft } from '../features/routine/draft'
import { createRoutine } from '../features/routine/writes'
import { setWeightUnit } from '../theme/preferences'
import RoutineEditorPage, { catalogueExerciseIds } from './RoutineEditorPage'

// The real implementations serve every test by default; individual tests override one function's
// behaviour (e.g. to make a write reject) with `mockRejectedValueOnce` without disturbing the rest.
vi.mock('../features/routine/writes', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../features/routine/writes')>()
  return {
    ...actual,
    createRoutine: vi.fn(actual.createRoutine),
    updateRoutine: vi.fn(actual.updateRoutine),
    deleteRoutine: vi.fn(actual.deleteRoutine),
  }
})

beforeEach(async () => {
  localStorage.clear()
  await db.routines.clear()
  await db.outbox.clear()
  await db.exercises.clear()
  await db.places.clear()
  await db.workoutSessions.clear()
})

function renderAt(path: string | { pathname: string; state?: unknown }) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/routines/:id" element={<RoutineEditorPage />} />
        <Route path="/routines" element={<p>Routines list</p>} />
      </Routes>
    </MemoryRouter>,
  )
}

async function searchForExercise(user: ReturnType<typeof userEvent.setup>, query: string) {
  await user.click(screen.getByRole('button', { name: '+ Add exercise' }))
  await user.type(screen.getByLabelText('Search exercises'), query)
}

async function putRoutine(row: Pick<MirroredRow, 'id' | 'version'> & { data: MirroredRow['data'] }): Promise<void> {
  await db.routines.put({ updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, ...row })
}

describe('RoutineEditorPage — create', () => {
  it('should_createTheRoutineAndNavigateBack_when_savingANewRoutine', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: navigated, and both the mirror and the outbox carry the new routine
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const rows = await db.routines.toArray()
    expect(rows).toHaveLength(1)
    expect(rows[0]?.data.name).toBe('Push Day')
    expect((await db.outbox.toArray())[0]?.baseVersion).toBeNull()
  })

  it('should_omitAnUnsetPlaceFromTheOutboxPayload_when_savingANewRoutineWithNoPlaceChosen', async () => {
    // given: the Place picker is left untouched, so react-hook-form submits its default value, ''
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the mirror and the queued payload both carry `undefined`, never `''` — `placeId` is a
    // UUID column, and an empty string is not a well-formed one (RoutineSyncHandler rejects it as
    // malformed, silently, from the client's point of view, since a failed push is only ever shown
    // as a nonzero outbox count).
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const rows = await db.routines.toArray()
    expect(rows[0]?.data.placeId).toBeUndefined()
    const outboxPayload = (await db.outbox.toArray())[0]?.payload as Record<string, unknown> | undefined
    expect(outboxPayload?.placeId).toBeUndefined()
  })

  it('should_sendTheChosenPlaceId_when_savingARoutineWithAPlaceChosen', async () => {
    // given: Place is a real picker (Task 12) backed by `usePlaces()`, so the id it emits is
    // always one that exists — chosen here from a seeded place, not typed
    const user = userEvent.setup()
    const placeId = '018f0000-0000-7000-8000-0000000000d5'
    await db.places.put({
      id: placeId,
      version: 1,
      updatedAt: 'a',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Iron Vault', archived: false },
    })
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await screen.findByRole('option', { name: 'Iron Vault' })
    await user.selectOptions(screen.getByLabelText('Place'), placeId)
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the chosen id reaches both the mirror and the queued payload
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const rows = await db.routines.toArray()
    expect(rows[0]?.data.placeId).toBe(placeId)
    const outboxPayload = (await db.outbox.toArray())[0]?.payload as Record<string, unknown> | undefined
    expect(outboxPayload?.placeId).toBe(placeId)
  })

  // The version of this test that typed `Garage` into a raw text field is gone with the field.
  // The guard is not: a stored id still reaches it, which is what the test below covers.
  it('should_refuseToSave_when_theStoredPlaceIdIsNotAUuid', async () => {
    // given: a mirrored routine whose placeId is not an id at all. No server sends this — the
    // shape is the same one `schema.test.ts` constructs for `tableFor`'s default branch, "what
    // untrusted wire data looks like once it has been cast into the union without being validated
    // first — the only way this branch is reachable". `PlacePicker` finds no option matching the
    // value, so the <select> renders with nothing selected while the form still holds the bad
    // value, and it reaches `sanitizeRoutine` on save.
    const user = userEvent.setup()
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Mixed Day', placeId: 'Garage', exercises: [] } })

    // when
    renderAt('/routines/r1')
    await user.click(await screen.findByRole('button', { name: 'Save' }))

    // then: refused before the write, so nothing unbindable can reach the outbox and earn a
    // permanent MALFORMED dead-letter on push
    expect(await screen.findByText(/could not save/i)).toBeInTheDocument()
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_addAnExerciseFromThePicker_when_searchingTheLocalMirror', async () => {
    // given
    await db.exercises.put({
      id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Barbell Squat' },
    })
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Legs')
    await searchForExercise(user, 'squat')
    await waitFor(() => expect(screen.getByRole('button', { name: 'Barbell Squat' })).toBeInTheDocument())
    await user.click(screen.getByRole('button', { name: 'Barbell Squat' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the picked exercise is queued at position 0, the search box is cleared
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const rows = await db.routines.toArray()
    expect(rows[0]?.data.exercises).toEqual([
      // BR-01: a catalogue pick carries its id and an explicit null customName — the picker's
      // discriminated union sets exactly one of the pair.
      // `bodyweight` is absent, not false: this test never touches the checkbox, and an explicit
      // `false` would suppress the server's catalogue seed for good. `toEqual` still holds the
      // shape exactly — an actual `bodyweight: false` here would fail against this expectation.
      {
        id: expect.any(String) as string,
        exerciseId: 'x1',
        customName: null,
        orderIndex: 0,
        supersetGroup: null,
        kind: 'STRENGTH',
      },
    ])
  })

  it('should_selectCardio_when_aPickedExerciseDefaultsToCardio', async () => {
    // given: the mirrored exercise response supplies the default the entry will own from creation.
    await db.exercises.put({
      id: 'x2', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Treadmill', defaultKind: 'CARDIO' },
    })
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await searchForExercise(user, 'treadmill')
    await user.click(await screen.findByRole('button', { name: 'Treadmill' }))

    // then: the Kind control reflects the exercise default while remaining an entry-level control.
    expect(await screen.findByRole('button', { name: 'Cardio' })).toHaveAttribute('aria-pressed', 'true')
  })

  // Task 9 — the customName escape hatch: a routine entry may name a free-text exercise the
  // catalogue does not have. BR-01 (`exercise_id IS NOT NULL OR custom_name IS NOT NULL`) admits it.
  it('should_addAnExerciseByName_when_theCatalogueHasNoMatch', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Odd Day')
    await searchForExercise(user, 'Zercher Carry')
    await user.click(await screen.findByRole('button', { name: 'Add “Zercher Carry” by name' }))

    // then: the row reads as itself even with no catalogue row behind it
    expect(await screen.findByText('Zercher Carry')).toBeInTheDocument()

    // and: saving queues the entry with a null exerciseId and the customName intact — a dropped
    // customName here would fail the server's CHECK constraint on push
    await user.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const queued = (await db.outbox.toArray())[0]?.payload as { exercises: Record<string, unknown>[] }
    expect(queued.exercises[0]?.exerciseId).toBeNull()
    expect(queued.exercises[0]?.customName).toBe('Zercher Carry')
  })
})

describe('RoutineEditorPage — edit', () => {
  // Task 9 — the edit flow re-hydrates exercises through react-hook-form's `reset`, not `append`,
  // so this is the only test that exercises the `field.exerciseId === null` row-label branch and
  // the name-prefill effect via `reset`. It loads a routine that mixes a by-name entry (null
  // `exerciseId`) and a catalogue entry, and asserts both render their real label: the by-name row
  // from its `customName`, the catalogue row from the resolved mirror name — the latter proving the
  // prefill effect handled the null-id entry without dropping the rest. (It does not guard the
  // null filter itself: Dexie's `getMany` skips null keys, so removing the filter changes nothing
  // observable here — `catalogueExerciseIds`' own unit tests are that guard.)
  it('should_renderBothAByNameEntryAndACatalogueEntry_when_editingARoutineThatMixesThem', async () => {
    // given: a catalogue exercise mirrored locally, and a routine whose first entry is by-name
    await db.exercises.put({
      id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Barbell Squat' },
    })
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Mixed Day',
        exercises: [
          { id: 'e1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0 },
          { id: 'e2', exerciseId: 'x1', orderIndex: 1 },
        ],
      },
    })

    // when
    renderAt('/routines/r1')

    // then: the by-name row stands on its customName (reset preserved the null exerciseId)...
    expect(await screen.findByText('Zercher Carry')).toBeInTheDocument()
    // ...and the catalogue row still resolves its name from the mirror — the prefill effect looked
    // up the one real id and ignored the by-name entry
    expect(await screen.findByText('Barbell Squat')).toBeInTheDocument()
    expect(screen.queryByText('x1')).not.toBeInTheDocument()
  })

  // Fix round 2, finding 3: same root cause as `de1e36c`. A by-name entry is `exerciseId: null`
  // server-side, and `default-property-inclusion: non_null` drops the field from the response
  // entirely — so the mirrored row carries `undefined`, not `null`. A strict `=== null` guard is
  // false for it, and the row fell through to `name ?? field.exerciseId`, rendering blank.
  it('should_renderTheCustomName_when_aByNameEntryOmitsExerciseIdEntirely', async () => {
    // given: the shape a by-name entry actually arrives in from the server — no `exerciseId` key
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Odd Day',
        exercises: [{ id: 'e1', customName: 'Zercher Carry', orderIndex: 0 }],
      },
    })

    // when
    renderAt('/routines/r1')

    // then: the row reads as itself, not as a blank label
    expect(await screen.findByText('Zercher Carry')).toBeInTheDocument()
  })

  // RULING 3, behaviour 2: a selected archived place must not be silently dropped. If the picker
  // built its option list from active places alone, opening this editor would render the `<select>`
  // with nothing matching `placeId`, and saving without touching the field would queue `placeId:
  // undefined` — a change the user never made.
  it('should_notClearAnArchivedPlace_when_openingTheEditorAndSavingWithNoOtherChanges', async () => {
    // given: a routine whose place has since been archived
    const archivedPlaceId = '018f0000-0000-7000-8000-0000000000d7'
    await db.places.put({
      id: archivedPlaceId,
      version: 2,
      updatedAt: 'a',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Old Gym', archived: true },
    })
    await putRoutine({
      id: 'r1',
      version: 3,
      data: { name: 'Push Day', placeId: archivedPlaceId, exercises: [] },
    })
    const user = userEvent.setup()

    // when: open the editor and save without touching the Place field
    renderAt('/routines/r1')
    await screen.findByDisplayValue('Push Day')
    // the archived place's name resolved rather than the field silently clearing
    expect(await screen.findByText('Old Gym (archived)')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the archived id survives the round trip, unchanged
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const rows = await db.routines.toArray()
    expect(rows[0]?.data.placeId).toBe(archivedPlaceId)
  })

  it('should_logAndNotCrash_when_theExerciseNamePrefillLookupFails', async () => {
    // given: a routine with a catalogue entry, and a `db.exercises.bulkGet` that rejects — the db
    // closed by a sign-out mid-render, or a quota error. Without a `.catch` the rejection escaped
    // as an unhandled rejection; the house pattern (useSyncLoop, SignOutControl) is to handle it.
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {})
    const bulkGetSpy = vi
      .spyOn(db.exercises, 'bulkGet')
      .mockRejectedValue(new Error('DatabaseClosedError'))
    await putRoutine({
      id: 'r1',
      version: 3,
      data: { name: 'Pull Day', exercises: [{ id: 'e1', exerciseId: 'x1', orderIndex: 0 }] },
    })

    // when
    renderAt('/routines/r1')
    await screen.findByDisplayValue('Pull Day')

    // then: the rejection was handled by the effect's own `.catch`, not left to escape
    await waitFor(() =>
      expect(errorSpy).toHaveBeenCalledWith(
        'Could not load exercise names for the routine editor:',
        expect.any(Error),
      ),
    )
    bulkGetSpy.mockRestore()
    errorSpy.mockRestore()
  })

  it('should_prefillTheFormFromTheExistingRoutine_when_editing', async () => {
    // given
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Pull Day', exercises: [] } })

    // when
    renderAt('/routines/r1')

    // then
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Pull Day'))
  })

  it('should_sendTheServerVersionItLastSaw_when_savingAnEdit', async () => {
    // given
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Pull Day', exercises: [] } })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Pull Day'))

    // when
    await user.clear(screen.getByLabelText('Name'))
    await user.type(screen.getByLabelText('Name'), 'Pull Day v2')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    expect((await db.routines.get('r1'))?.data.name).toBe('Pull Day v2')
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.baseVersion).toBe(3)
  })

  it('should_sendTheVersionTheFormWasFilledFrom_when_aPullMovesTheRowMidEdit', async () => {
    // given: the user opens a routine at version 3 and starts editing
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Push Day', exercises: [] } })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await screen.findByDisplayValue('Push Day')

    // when: a background pull rewrites the row to version 4 — the form deliberately does not
    // re-populate, so the user is still looking at, and editing, what version 3 said
    await putRoutine({ id: 'r1', version: 4, data: { name: 'Pulled Name', exercises: [] } })
    await user.clear(screen.getByLabelText(/name/i))
    await user.type(screen.getByLabelText(/name/i), 'Edited Offline')
    await user.click(screen.getByRole('button', { name: /save/i }))

    // then: 3, not 4. Sending 4 would assert the user based this edit on a version they were never
    // shown, the server would accept it, and the pulled change would be gone with no conflict
    // raised — the silent overwrite Key Decision 2 forbids.
    await waitFor(async () => {
      const queued = await db.outbox.get(['ROUTINE', 'r1'])
      expect(queued?.baseVersion).toBe(3)
    })
  })

  it('should_reorderExercisesByArrayPosition_when_movedAndSaved', async () => {
    // given: two exercises in their original server order
    await db.exercises.bulkPut([
      { id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Squat' } },
      { id: 'x2', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Bench' } },
    ])
    await putRoutine({
      id: 'r1',
      version: 0,
      data: {
        name: 'Full Body',
        exercises: [
          { id: 'e1', exerciseId: 'x1', orderIndex: 0 },
          { id: 'e2', exerciseId: 'x2', orderIndex: 1 },
        ],
      },
    })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByText('Bench')).toBeInTheDocument())

    // when: move the second exercise (Bench) above the first
    await user.click(screen.getByRole('button', { name: 'Edit Bench' }))
    await user.click(screen.getByRole('button', { name: 'Move up' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: orderIndex is recomputed from array position, not carried over from the server values —
    // the editor authors relative order only and adopts what the server sends back on the next pull
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const saved = (await db.routines.get('r1'))?.data.exercises as { exerciseId: string; orderIndex: number }[]
    expect(saved.map((exercise) => [exercise.exerciseId, exercise.orderIndex])).toEqual([
      ['x2', 0],
      ['x1', 1],
    ])
  })

  it('should_removeTheRoutineAndQueueTheDelete_when_deleting', async () => {
    // given
    await putRoutine({ id: 'r1', version: 2, data: { name: 'Pull Day', exercises: [] } })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Pull Day'))

    // when
    await user.click(screen.getByRole('button', { name: 'More' }))
    await user.click(screen.getByRole('button', { name: 'Delete…' }))
    await user.click(screen.getByRole('button', { name: 'Delete routine' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    expect(await db.routines.get('r1')).toBeUndefined()
    expect((await db.outbox.get(['ROUTINE', 'r1']))?.operation).toBe('DELETE')
  })

  it('should_showRoutineNotFound_when_theIdDoesNotExist', async () => {
    // given: no routine 'absent' — routines resolves to an empty list

    // when
    renderAt('/routines/absent')

    // then
    await waitFor(() => expect(screen.getByText('Routine not found.')).toBeInTheDocument())
  })
})

describe('RoutineEditorPage — route reuse across ids', () => {
  // `MemoryRouter`'s `initialEntries` is only read on its first render — re-rendering the same
  // tree with a different path does not move the router's own history, so it cannot exercise
  // "the param changed without an unmount". A real in-app navigation does, so this drives one:
  // a `Link` rendered alongside the routed editor, clicked the way a future editor-to-editor link
  // (e.g. Task 13's conflict banner) would drive it, inside the one `MemoryRouter` both editors
  // share.
  function renderWithLinkToAnotherEditor(fromId: string, toId: string) {
    return render(
      <MemoryRouter initialEntries={[`/routines/${fromId}`]}>
        <Routes>
          <Route
            path="/routines/:id"
            element={
              <>
                <Link to={`/routines/${toId}`}>Go to other routine</Link>
                <RoutineEditorPage />
              </>
            }
          />
          <Route path="/routines" element={<p>Routines list</p>} />
        </Routes>
      </MemoryRouter>,
    )
  }

  it('should_showTheSecondRoutine_when_navigatingFromOneEditorToAnother', async () => {
    // given: two routines, and the user opens the first
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Push Day', exercises: [] } })
    await putRoutine({ id: 'r2', version: 7, data: { name: 'Pull Day', exercises: [] } })
    const user = userEvent.setup()
    renderWithLinkToAnotherEditor('r1', 'r2')
    await screen.findByDisplayValue('Push Day')

    // when: the route param changes to the second without the component unmounting
    await user.click(screen.getByRole('link', { name: 'Go to other routine' }))

    // then: the form belongs to the routine on screen. Reusing the instance would leave 'Push Day'
    // in the field and r1's version captured in the ref, so a save here would assert r1's version
    // against r2's row.
    await screen.findByDisplayValue('Pull Day')
  })
})

describe('RoutineEditorPage — write failures', () => {
  it('should_showAnErrorAndStayOnTheForm_when_theWriteRejects', async () => {
    // given
    vi.mocked(createRoutine).mockRejectedValueOnce(new Error('quota exceeded'))
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: a user-facing message, and the input is not lost by navigating away
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent(/could not save/i))
    expect(screen.queryByText('Routines list')).not.toBeInTheDocument()
    expect(screen.getByLabelText('Name')).toHaveValue('Push Day')
  })
})

describe('RoutineEditorPage — sanitizing sets and reps', () => {
  it('should_omitSetsAndReps_when_theyAreLeftUntouched', async () => {
    // given: an untouched number input submits as NaN (react-hook-form's valueAsNumber on an
    // empty field), and NaN does not survive JSON.stringify — it becomes null, into a numeric
    // column. Neither NaN nor "" belongs in the mirror or the outbox payload.
    await db.exercises.put({
      id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Barbell Squat' },
    })
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when
    await user.type(screen.getByLabelText('Name'), 'Legs')
    await searchForExercise(user, 'squat')
    await waitFor(() => expect(screen.getByRole('button', { name: 'Barbell Squat' })).toBeInTheDocument())
    await user.click(screen.getByRole('button', { name: 'Barbell Squat' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: neither field survives as NaN, "", or null — the values a raw, untouched form submits
    await waitFor(async () => {
      const routineId = (await db.routines.toArray())[0]!.id
      const queued = await db.outbox.get(['ROUTINE', routineId])
      const exercise = (queued?.payload as { exercises: Record<string, unknown>[] }).exercises[0]!
      const bad = [NaN, '', null]
      expect(bad).not.toContainEqual(exercise.targetSets)
      expect(bad).not.toContainEqual(exercise.targetReps)
    })
  })

  type Targets = { exercises: { targetSets?: number; targetRestSeconds?: number }[] }

  async function saveByFormSubmit() {
    // Submits the handler directly, bypassing HTML range/step validation on purpose: the sanitizer
    // must hold for legacy and programmatic values the browser never gets to check.
    fireEvent.submit(screen.getByRole('button', { name: 'Save' }).closest('form')!)
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
  }

  it.each([-1, 1.5, Number.POSITIVE_INFINITY])(
    'should_dropInvalidTargets_when_savingLoadedRoutine_%s',
    async (value) => {
      // Given
      await putRoutine({
        id: 'r1',
        version: 3,
        data: {
          name: 'Push Day',
          exercises: [
            { id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0, targetSets: value, targetRestSeconds: value },
          ],
        },
      })
      renderAt('/routines/r1')
      await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))
      // When
      await saveByFormSubmit()
      // Then
      const payload = (await db.outbox.toArray())[0]?.payload as Targets
      expect(payload.exercises[0]?.targetSets).toBeUndefined()
      expect(payload.exercises[0]?.targetRestSeconds).toBeUndefined()
      const mirror = (await db.routines.get('r1'))?.data.exercises as Targets['exercises']
      expect(mirror[0]?.targetSets).toBeUndefined()
      expect(mirror[0]?.targetRestSeconds).toBeUndefined()
    },
  )

  it('should_keepZeroTargets_when_savingLoadedRoutine', async () => {
    // Given
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Push Day',
        exercises: [{ id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0, targetSets: 0, targetRestSeconds: 0 }],
      },
    })
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))
    // When
    await saveByFormSubmit()
    // Then
    const payload = (await db.outbox.toArray())[0]?.payload as Targets
    expect(payload.exercises[0]?.targetSets).toBe(0)
    expect(payload.exercises[0]?.targetRestSeconds).toBe(0)
    const mirror = (await db.routines.get('r1'))?.data.exercises as Targets['exercises']
    expect(mirror[0]?.targetSets).toBe(0)
    expect(mirror[0]?.targetRestSeconds).toBe(0)
  })

  it('should_keepZeroTargets_when_typedOnANewRoutine', async () => {
    // Given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))
    // When: sets are a plain count on a timed entry; a lift has a row per set
    await user.click(within(screen.getByRole('group', { name: 'Logged as' })).getByRole('button', { name: 'Hold' }))
    await user.type(screen.getByLabelText('Target sets'), '0')
    await user.selectOptions(screen.getByLabelText('Target rest seconds'), '0')
    await user.click(screen.getByRole('button', { name: 'Save' }))
    // Then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as Targets
    expect(payload.exercises[0]?.targetSets).toBe(0)
    expect(payload.exercises[0]?.targetRestSeconds).toBe(0)
    const mirror = (await db.routines.toArray())[0]?.data.exercises as Targets['exercises']
    expect(mirror[0]?.targetSets).toBe(0)
    expect(mirror[0]?.targetRestSeconds).toBe(0)
  })

  it('should_dropNegativeTargets_when_typedOnANewRoutine', async () => {
    // Given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))
    await user.click(within(screen.getByRole('group', { name: 'Logged as' })).getByRole('button', { name: 'Hold' }))
    await user.type(screen.getByLabelText('Target sets'), '-1')
    // Rest is a select now: a negative rest cannot be entered. Legacy negatives are covered above.
    // When
    await saveByFormSubmit()
    // Then
    const payload = (await db.outbox.toArray())[0]?.payload as Targets
    expect(payload.exercises[0]?.targetSets).toBeUndefined()
    expect(payload.exercises[0]?.targetRestSeconds).toBeUndefined()
    const mirror = (await db.routines.toArray())[0]?.data.exercises as Targets['exercises']
    expect(mirror[0]?.targetSets).toBeUndefined()
    expect(mirror[0]?.targetRestSeconds).toBeUndefined()
  })

  it('should_keepTargetsUndefined_when_inputsAreEmpty', async () => {
    // Given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))
    // When
    await user.click(screen.getByRole('button', { name: 'Save' }))
    // Then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as Targets
    expect(payload.exercises[0]?.targetSets).toBeUndefined()
    expect(payload.exercises[0]?.targetRestSeconds).toBeUndefined()
  })

  it('should_floorTargetInputsAtZero_when_rendered', async () => {
    // Given
    const user = userEvent.setup()
    renderAt('/routines/new')
    // When
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))
    await user.click(within(screen.getByRole('group', { name: 'Logged as' })).getByRole('button', { name: 'Hold' }))
    // Then
    expect(screen.getByLabelText('Target sets')).toHaveAttribute('min', '0')
    expect(screen.getByRole('option', { name: '0 s' })).toHaveValue('0')
  })
})

describe('RoutineEditorPage — the per-entry fields', () => {
  it('should_showTheTargetTimeInput_when_theEntryKindIsTimed', async () => {
    // given: a new routine with one entry whose kind changes from the default strength kind
    const user = userEvent.setup()
    renderAt('/routines/new')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Hold' }))

    // then: a time target is meaningful for the timed kind
    expect(screen.getByLabelText('Target time seconds')).toBeInTheDocument()
  })

  it('should_hideTheTargetTimeInput_when_theEntryKindIsStrength', async () => {
    // given: a new entry starts as a strength entry
    const user = userEvent.setup()
    renderAt('/routines/new')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))

    // when / then: strength entries have no time prescription control
    expect(screen.queryByLabelText('Target time seconds')).not.toBeInTheDocument()
  })

  it('should_prefillTheTargetTimeInput_when_editingATimedEntry', async () => {
    // given: a timed entry that the change feed already stored with its target
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Core',
        exercises: [{ id: 'e1', exerciseId: null, customName: 'Plank', orderIndex: 0, kind: 'HOLD', targetDurationSeconds: 45 }],
      },
    })

    // when
    renderAt('/routines/r1')

    // then: draftFromRowData preserved the stored target through the form reset
    await userEvent.setup().click(await screen.findByRole('button', { name: 'Edit Plank' }))
    expect(await screen.findByLabelText('Target time seconds')).toHaveValue(45)
  })

  it('should_sendTheTimedEntryTargetToTheOutbox_when_saving', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Core')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))
    await user.click(screen.getByRole('button', { name: 'Hold' }))

    // when
    await user.type(screen.getByLabelText('Target time seconds'), '60')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { targetDurationSeconds?: number }[]
    }
    expect(payload.exercises[0]?.targetDurationSeconds).toBe(60)
  })

  it('should_omitTheTimedEntryTarget_when_itIsZero', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Core')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))
    await user.click(screen.getByRole('button', { name: 'Hold' }))

    // when
    await user.type(screen.getByLabelText('Target time seconds'), '0')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: Record<string, unknown>[]
    }
    expect(payload.exercises[0]?.targetDurationSeconds).toBeUndefined()
  })

  it('should_omitTheTimedEntryTarget_when_itIsNegative', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Core')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))
    await user.click(screen.getByRole('button', { name: 'Hold' }))

    // when
    await user.type(screen.getByLabelText('Target time seconds'), '-5')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: Record<string, unknown>[]
    }
    expect(payload.exercises[0]?.targetDurationSeconds).toBeUndefined()
  })

  it('should_omitTheTimedEntryTarget_when_theInputIsEmptied', async () => {
    // given: valueAsNumber produces NaN after a populated numeric input is cleared
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Core')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))
    await user.click(screen.getByRole('button', { name: 'Hold' }))
    const targetTime = screen.getByLabelText('Target time seconds')
    await user.type(targetTime, '60')

    // when
    await user.clear(targetTime)
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: Record<string, unknown>[]
    }
    expect(payload.exercises[0]?.targetDurationSeconds).toBeUndefined()
  })

  it('should_keepTheTimedEntryTarget_when_theKindChangesToStrength', async () => {
    // given: a saved target remains data even after strength hides its editing control
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Core')
    await searchForExercise(user, 'Plank')
    await user.click(await screen.findByRole('button', { name: 'Add “Plank” by name' }))
    await user.click(screen.getByRole('button', { name: 'Hold' }))
    await user.type(screen.getByLabelText('Target time seconds'), '60')

    // when
    await user.click(screen.getByRole('button', { name: 'Strength' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: switching kind hides the control without deleting the stored prescription
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { targetDurationSeconds?: number }[]
    }
    expect(payload.exercises[0]?.targetDurationSeconds).toBe(60)
  })

  it('should_sendTheChosenKind_when_theEntryIsNotStrength', async () => {
    // given: compose.ts falls back to STRENGTH when a routine names no kind, and nothing has ever
    // written one — so a cardio entry has always composed a session asking for reps and offering a
    // plate calculator. This is the test that closes that.
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Conditioning')
    await searchForExercise(user, 'Airdyne')
    await user.click(await screen.findByRole('button', { name: 'Add “Airdyne” by name' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Cardio' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: { kind?: string }[] }
    expect(payload.exercises[0]?.kind).toBe('CARDIO')
  })

  it('should_sendTheRestTargetAndNote_when_bothAreFilled', async () => {
    // given: restTimer.ts reads `set.restSeconds ?? exercise.targetRestSeconds ?? null`, and the
    // middle term has never been non-null from this client
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))

    // when
    await user.selectOptions(screen.getByLabelText('Target rest seconds'), '90')
    await user.type(screen.getByLabelText('Exercise note'), 'pause at the chest')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { targetRestSeconds?: number; note?: string }[]
    }
    expect(payload.exercises[0]?.targetRestSeconds).toBe(90)
    expect(payload.exercises[0]?.note).toBe('pause at the chest')
  })

  it('should_omitAnUntouchedRestTarget_when_savingTheEntry', async () => {
    // given: an untouched number input submits NaN via valueAsNumber, which is not a value the
    // mirror or the outbox should carry — the same treatment targetSets already gets
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Add “Bench” by name' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: Record<string, unknown>[]
    }
    expect(payload.exercises[0]?.targetRestSeconds).toBeUndefined()
    expect(payload.exercises[0]?.note).toBeUndefined()
  })

  // Fix round 2, finding 1 (CRITICAL): `bodyweight` absent and `bodyweight: false` mean different
  // things to the server. `RoutineExerciseResolver.withSeededBodyweight` seeds the flag from the
  // catalogue's `equipment` value only when `entry.bodyweight() == null && entry.exerciseId() !=
  // null`, so an explicit `false` suppresses the seed permanently — a pull-up added from the
  // catalogue is stored `is_bodyweight = false`, and `SetRow`'s `offerPlates` then offers a barbell
  // plate calculator for it while `weightKg` silently means *total moved* instead of *added* load.
  it('should_omitBodyweight_when_aCatalogueEntryIsAddedAndTheFlagIsNeverTouched', async () => {
    // given: a catalogue exercise the server could seed the flag for
    await db.exercises.put({
      id: 'x1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { name: 'Pull-up' },
    })
    const user = userEvent.setup()
    renderAt('/routines/new')

    // when: added from the picker and saved without ever touching the Bodyweight checkbox
    await user.type(screen.getByLabelText('Name'), 'Pull Day')
    await searchForExercise(user, 'pull')
    await user.click(await screen.findByRole('button', { name: /^Pull-up/ }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the key is *absent*, not `undefined` — `toEqual` ignores undefined keys, and it is the
    // key's presence in the JSON that decides whether the server seeds
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: Record<string, unknown>[] }
    expect('bodyweight' in payload.exercises[0]!).toBe(false)
  })

  // Spec §10 asks for `targetRestSeconds` and `note` persisting through a **load-edit-save** cycle;
  // it was only ever tested as create-and-save. The load path is the different one, and the
  // interesting one: it goes through `exercisesFromRowData`'s unchecked cast, so a field the row
  // carries but `reset` does not re-register would be silently dropped on the next save.
  it('should_keepTheRestTargetAndNote_when_aLoadedRoutineIsEditedAndSaved', async () => {
    // given: a routine already carrying both fields, plus one entry that omits `note` the way a
    // pulled row does
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Push Day',
        exercises: [
          {
            id: 'e1',
            exerciseId: null,
            customName: 'Bench',
            orderIndex: 0,
            targetRestSeconds: 90,
            note: 'pause at the chest',
          },
          { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1, targetRestSeconds: 60 },
        ],
      },
    })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))

    // then: both fields are on screen holding what the row said
    await user.click(screen.getByRole('button', { name: 'Edit Bench' }))
    expect(screen.getByLabelText('Target rest seconds')).toHaveValue('90')
    expect(screen.getByLabelText('Exercise note')).toHaveValue('pause at the chest')

    // when: one of them is edited and the routine saved
    await user.click(screen.getByRole('button', { name: 'Edit Row' }))
    await user.selectOptions(screen.getByLabelText('Target rest seconds'), '120')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the edit lands, and the untouched entry's values survive the round trip
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.get(['ROUTINE', 'r1']))?.payload as {
      exercises: { targetRestSeconds?: number; note?: string }[]
    }
    expect(payload.exercises[0]?.targetRestSeconds).toBe(90)
    expect(payload.exercises[0]?.note).toBe('pause at the chest')
    expect(payload.exercises[1]?.targetRestSeconds).toBe(120)
    expect(payload.exercises[1]?.note).toBeUndefined()
  })

  it('should_sendBodyweightTrue_when_theFlagIsTicked', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Pull Day')
    await searchForExercise(user, 'Pull-up')
    await user.click(await screen.findByRole('button', { name: 'Add “Pull-up” by name' }))

    // when
    await user.click(screen.getByLabelText('Bodyweight'))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: { bodyweight?: boolean }[] }
    expect(payload.exercises[0]?.bodyweight).toBe(true)
  })

  // The other half of the absence rule: absence must mean "nobody has said", not "false". An
  // explicit un-tick is a stated answer and has to survive, or the server would re-seed the flag
  // from the catalogue and overrule the user.
  it('should_sendBodyweightFalse_when_theFlagIsTickedThenUnticked', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Pull Day')
    await searchForExercise(user, 'Pull-up')
    await user.click(await screen.findByRole('button', { name: 'Add “Pull-up” by name' }))

    // when
    await user.click(screen.getByLabelText('Bodyweight'))
    await user.click(screen.getByLabelText('Bodyweight'))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: `false`, and present — not omitted back into "nobody has said"
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: Record<string, unknown>[] }
    expect('bodyweight' in payload.exercises[0]!).toBe(true)
    expect(payload.exercises[0]?.bodyweight).toBe(false)
  })

  // The checkbox is rendered uncontrolled from `defaultChecked` rather than `register`ed, so this
  // is the guard on the load path: an entry the server has already answered for must render with
  // the right box state and send that same answer back untouched.
  it('should_carryTheServersAnswerBackUnchanged_when_aLoadedEntryIsSavedWithoutTouchingTheFlag', async () => {
    // given: one entry the server states is bodyweight, one it states is not
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Pull Day',
        exercises: [
          { id: 'e1', exerciseId: null, customName: 'Pull-up', orderIndex: 0, bodyweight: true },
          { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1, bodyweight: false },
        ],
      },
    })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Pull Day'))

    // then: the boxes show what the row says
    await user.click(screen.getByRole('button', { name: 'Edit Pull-up' }))
    expect(screen.getByLabelText('Bodyweight')).toBeChecked()
    await user.click(screen.getByRole('button', { name: 'Edit Row' }))
    expect(screen.getByLabelText('Bodyweight')).not.toBeChecked()

    // when: saved with the flags untouched
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: both stated answers go back verbatim — the `false` is not lost to the absence rule
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: { bodyweight?: boolean }[] }
    expect(payload.exercises.map((e) => e.bodyweight)).toEqual([true, false])
  })
})

describe('RoutineEditorPage — supersets', () => {
  /**
   * Adds `count` by-name entries, so a test can reach the gaps between them.
   *
   * Ruling F-2: the brief's own snippet used a picker flow ("Add exercise" button, "Exercise
   * name" label, "Add" button) that does not exist. `ExercisePicker` labels its search/by-name
   * input "Add exercise" and the confirm button's accessible name embeds the typed text — the
   * idiom every other test in this file already uses.
   */
  async function addEntries(user: ReturnType<typeof userEvent.setup>, names: string[]) {
    for (const name of names) {
      await searchForExercise(user, name)
      await user.click(await screen.findByRole('button', { name: `Add “${name}” by name` }))
    }
  }

  it('should_giveBothEntriesOneKey_when_theGapBetweenThemIsLinked', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await addEntries(user, ['Bench', 'Row'])

    // when
    await user.click(screen.getByRole('button', { name: 'Superset with next exercise' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { supersetGroup: string | null }[]
    }
    expect(payload.exercises[0]?.supersetGroup).not.toBeNull()
    expect(payload.exercises[0]?.supersetGroup).toBe(payload.exercises[1]?.supersetGroup)
  })

  it('should_clearAStrandedKey_when_aReorderSeparatesThePair', async () => {
    // given: three entries, the first two supersetted
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await addEntries(user, ['Bench', 'Row', 'Squat'])
    await user.click(screen.getAllByRole('button', { name: 'Superset with next exercise' })[0]!)

    // when: move the third entry up between the pair, stranding both keys
    await user.click(screen.getByRole('button', { name: 'Move up' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: no stranded key reaches the mirror or the outbox. If one did, the server would clear
    // it on apply and the client would not — leaving the mirror holding a superset the server has
    // never had, with no conflict or error to surface it.
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { supersetGroup: string | null }[]
    }
    expect(payload.exercises.map((e) => e.supersetGroup)).toEqual([null, null, null])
  })

  it('should_clearTheSurvivorsKey_when_itsPartnerIsRemoved', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await addEntries(user, ['Bench', 'Row'])
    await user.click(screen.getByRole('button', { name: 'Superset with next exercise' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Remove exercise' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { supersetGroup: string | null }[]
    }
    expect(payload.exercises.map((e) => e.supersetGroup)).toEqual([null])
  })

  it('should_splitThePair_when_aLinkedGapIsToggledOff', async () => {
    // given
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await addEntries(user, ['Bench', 'Row'])
    await user.click(screen.getByRole('button', { name: 'Superset with next exercise' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Break this superset' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { supersetGroup: string | null }[]
    }
    expect(payload.exercises.map((e) => e.supersetGroup)).toEqual([null, null])
  })

  it('should_preserveTypedValues_when_aGapIsToggled', async () => {
    // given: toggling replaces the whole field array, so it must be built from current VALUES —
    // `fields` from useFieldArray holds defaults, not what the user has typed since
    const user = userEvent.setup()
    renderAt('/routines/new')
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await addEntries(user, ['Bench', 'Row'])
    await user.click(screen.getByRole('button', { name: 'Edit Bench' }))
    for (let added = 1; added < 5; added++) await user.click(screen.getByRole('button', { name: 'Add set' }))

    // when
    await user.click(screen.getByRole('button', { name: 'Superset with next exercise' }))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { targetSets?: number }[]
    }
    expect(payload.exercises[0]?.targetSets).toBe(5)
  })

  // Fix round 1, finding 1: `withOrderIndex`'s `clearDangling` call was dead-untested — deleting
  // it left all other tests in this file green. It is the third moment: the guarantee that holds
  // however the draft was reached, not only through this editor's own reorder/remove paths (which
  // already run the rule themselves and could never produce this shape).
  it('should_clearAStrandedKey_when_anAlreadyStrandedRoutineIsSavedUnchanged', async () => {
    // given: entries 0 and 2 share a key with entry 1 (a different exercise) between them — a
    // shape neither the reorder nor remove handler could ever produce (both run `clearDangling`
    // themselves), standing in for a row written by an older build, or pulled from another device
    // whose write raced this one. Loaded as-is via `putRoutine`, bypassing every in-app path.
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Push Day',
        exercises: [
          { id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0, supersetGroup: 'stale-key' },
          { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1, supersetGroup: null },
          { id: 'e3', exerciseId: null, customName: 'Squat', orderIndex: 2, supersetGroup: 'stale-key' },
        ],
      },
    })
    const user = userEvent.setup()
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))

    // when: saved with no edit at all — only `withOrderIndex`'s own normalisation runs
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then: the stranded key never reaches the outbox payload. If it did, the server would clear
    // it on apply and the client's mirror would not — a silent divergence with no conflict raised.
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as {
      exercises: { supersetGroup: string | null }[]
    }
    expect(payload.exercises.map((e) => e.supersetGroup)).toEqual([null, null, null])
  })

  // Fix round 1, finding 2 (CRITICAL): a routine exercise with no superset arrives from the
  // server with `supersetGroup` omitted, not `null` — `application.yml` sets
  // `default-property-inclusion: non_null`, so Jackson drops the field. Before the fix,
  // `undefined !== null && undefined === undefined` reported every such adjacent pair as linked.
  it('should_renderNoLinkAsBroken_when_everyPulledEntryOmitsSupersetGroupEntirely', async () => {
    // given: an ordinary routine as it actually arrives from the server — the field is absent,
    // not set to null, on every entry
    await putRoutine({
      id: 'r1',
      version: 3,
      data: {
        name: 'Push Day',
        exercises: [
          { id: 'e1', exerciseId: null, customName: 'Bench', orderIndex: 0 },
          { id: 'e2', exerciseId: null, customName: 'Row', orderIndex: 1 },
        ],
      },
    })

    // when
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))

    // then: nothing renders as already linked — the one gap shows the unlinked affordance only
    expect(await screen.findByRole('button', { name: 'Superset with next exercise' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Break this superset' })).not.toBeInTheDocument()
  })
})

describe('catalogueExerciseIds', () => {
  // The name-prefill effect feeds this straight into `db.exercises.bulkGet`. A by-name entry's id
  // is null, and looking a null id up in the mirror is meaningless — `catalogueExerciseIds` names
  // exactly the resolvable set. Dexie's `getMany` skips null keys itself, so a stray null causes
  // no crash and no observable difference at the integration level; these two cases are what
  // actually bite if the filter is dropped, keeping the effect's input honest.
  it('should_dropByNameEntriesAndKeepCatalogueIds_when_theRoutineMixesBoth', () => {
    // given: one by-name entry (BR-01: null exerciseId + customName) and two catalogue entries
    const mixed = [
      { id: 'e1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0, supersetGroup: null },
      { id: 'e2', exerciseId: 'x1', orderIndex: 1, supersetGroup: null },
      { id: 'e3', exerciseId: 'x2', orderIndex: 2, supersetGroup: null },
    ]

    // when / then: only the resolvable ids, no null
    expect(catalogueExerciseIds(mixed)).toEqual(['x1', 'x2'])
  })

  // Fix round 2, finding 3: the predicate is declared `exerciseId is string`, and a strict
  // `!== null` let an `undefined` through it — a lie the type system cannot catch, because
  // `exercisesFromRowData`'s own cast is what produced the `undefined` in the first place. Benign
  // today only because Dexie's `getMany` has its own `if (key != null)` guard; the predicate has to
  // be true on its own terms, not by a downstream tolerance it does not know about.
  it('should_dropAnEntryThatOmitsExerciseIdEntirely_when_theRowCameFromTheServer', () => {
    // given: the cast is deliberate and mirrors `exercisesFromRowData` exactly — the production
    // path that hands this function a shape the declared type says is impossible
    const pulled = [
      { id: 'e1', customName: 'Zercher Carry', orderIndex: 0, supersetGroup: null },
      { id: 'e2', exerciseId: 'x1', orderIndex: 1, supersetGroup: null },
    ] as unknown as Parameters<typeof catalogueExerciseIds>[0]

    // when / then: no `undefined` reaches the mirror lookup
    expect(catalogueExerciseIds(pulled)).toEqual(['x1'])
  })

  it('should_returnAnEmptyArray_when_everyEntryIsByName', () => {
    // given / when / then
    expect(
      catalogueExerciseIds([
        { id: 'e1', exerciseId: null, customName: 'Zercher Carry', orderIndex: 0, supersetGroup: null },
      ]),
    ).toEqual([])
  })
})

describe('RoutineEditorPage — archive', () => {
  it('should_sendArchivedTrue_when_theRoutineIsArchived', async () => {
    // given: ReplaceRoutineRequest accepts `archived`, and RoutineSyncHandler applies a pushed
    // UPSERT through `replace` — so this rides the outbox and works offline, with no new route
    const user = userEvent.setup()
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Push Day', exercises: [] } })
    renderAt('/routines/r1')
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))

    // when
    await user.click(screen.getByRole('button', { name: 'More' }))
    await user.click(screen.getByLabelText('Archived'))
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    expect(((await db.outbox.toArray())[0]?.payload as { archived?: boolean }).archived).toBe(true)
  })

  // Fix round 2, finding 2: the create path binds to `CreateRoutineRequest`, which deliberately
  // does not accept `archived` — "a new routine is active, and the origin is set only by
  // `RoutineService.duplicate`. The server owns both." So a routine created with the box ticked
  // recorded `archived: true` in the mirror, active on the server, and the next pull silently
  // un-archived it: no conflict, no error, no dead letter. A routine you are creating has no state
  // to archive, so the control does not belong on that route at all.
  it('should_notOfferTheArchivedControl_when_creatingARoutine', async () => {
    // given / when
    renderAt('/routines/new')

    // then
    expect(await screen.findByLabelText('Name')).toBeInTheDocument()
    expect(screen.queryByLabelText('Archived')).not.toBeInTheDocument()
  })

  it('should_offerTheArchivedControl_when_editingAnExistingRoutine', async () => {
    // given: an existing routine does have a state to archive, and `ReplaceRoutineRequest` accepts
    // the field — so the control belongs here and only here
    await putRoutine({ id: 'r1', version: 3, data: { name: 'Push Day', exercises: [] } })

    // when
    renderAt('/routines/r1')

    // then
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Push Day'))
    await userEvent.setup().click(screen.getByRole('button', { name: 'More' }))
    expect(screen.getByLabelText('Archived')).toBeInTheDocument()
  })

  it('should_enqueuePayloadWithTargetWeightKg_when_savingAStrengthEntryWithStartingWeightInPounds', async () => {
    setWeightUnit('lb')
    const user = userEvent.setup()
    await db.exercises.put({
      id: 'x-bench',
      version: 1,
      updatedAt: 'a',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Bench Press', defaultKind: 'STRENGTH' },
    })
    renderAt('/routines/new')

    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await searchForExercise(user, 'Bench')
    await user.click(await screen.findByRole('button', { name: 'Bench Press' }))

    const startingWeightInput = await screen.findByLabelText('Set 1 starting weight')
    expect(startingWeightInput).toBeInTheDocument()
    await user.type(startingWeightInput, '135')

    await user.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    const payload = (await db.outbox.toArray())[0]?.payload as { exercises: { targetWeightKg?: number }[] }
    expect(payload.exercises[0]?.targetWeightKg).toBe(61.23)
  })

  it('should_notShowStartingWeightField_when_exerciseKindIsCardio', async () => {
    const user = userEvent.setup()
    await db.exercises.put({
      id: 'x-treadmill',
      version: 1,
      updatedAt: 'a',
      deletedAt: null,
      clientUpdatedAt: null,
      data: { name: 'Treadmill', defaultKind: 'CARDIO' },
    })
    renderAt('/routines/new')

    await user.type(screen.getByLabelText('Name'), 'Cardio Day')
    await searchForExercise(user, 'Treadmill')
    await user.click(await screen.findByRole('button', { name: 'Treadmill' }))

    await screen.findByRole('button', { name: /Edit Treadmill/i })
    expect(screen.queryByLabelText('Set 1 starting weight')).not.toBeInTheDocument()
  })
})


it('should_disableShareAndExplainConnection_when_editorIsOffline', async () => {
  const user = userEvent.setup()
  await putRoutine({ id: 'r-share', version: 1, data: { name: 'Push', archived: false, exercises: [] } })
  Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
  window.dispatchEvent(new Event('offline'))
  try {
    renderAt('/routines/r-share')
    await screen.findByDisplayValue('Push')
    await user.click(screen.getByRole('button', { name: 'More' }))
    expect(screen.getByRole('button', { name: 'Share' })).toBeDisabled()
    expect(screen.getByText('Sharing needs a connection')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Duplicate' })).toBeEnabled()
  } finally {
    Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
    window.dispatchEvent(new Event('online'))
  }
})

describe('RoutineEditorPage — savedFromSession notice', () => {
  it('should_showTheSavedFromSessionNotice_once_when_openedFromTheSheet', async () => {
    // Given
    await putRoutine({ id: 'r-saved-1', version: 1, data: { name: 'Leg Day', archived: false, exercises: [] } })

    // When: opened with savedFromSession router state
    renderAt({ pathname: '/routines/r-saved-1', state: { savedFromSession: '2026-10-09' } })

    // Then: one-time notice is shown with formatted date
    const notice = await screen.findByRole('status')
    expect(notice).toHaveTextContent(
      'Saved from your session on Fri 9 Oct. Check the targets, then use it from Today.',
    )
  })

  it('should_showTheUpdatedNotice_once_when_openedAfterAnUpdateFromASession', async () => {
    // Given
    await putRoutine({ id: 'r-updated-1', version: 4, data: { name: 'Push A', archived: false, exercises: [] } })
    function Probe() {
      return <p data-testid="state">{JSON.stringify(useLocation().state)}</p>
    }

    // When: opened with updatedFromSession router state
    render(
      <MemoryRouter initialEntries={[{ pathname: '/routines/r-updated-1', state: { updatedFromSession: '2026-10-09' } }]}>
        <Routes><Route path="/routines/:id" element={<><RoutineEditorPage /><Probe /></>} /></Routes>
      </MemoryRouter>,
    )

    // Then: the one-time notice says Updated, and the state is cleared so it does not come back
    expect(await screen.findByRole('status')).toHaveTextContent(
      'Updated from your session on Fri 9 Oct. Check the targets, then use it from Today.',
    )
    await waitFor(() => expect(screen.getByTestId('state')).toHaveTextContent('null'))
  })

  it('should_keepTheSearchAndHash_when_theNoticeStateIsCleared', async () => {
    // Given
    await putRoutine({ id: 'r-saved-3', version: 1, data: { name: 'Push Day', archived: false, exercises: [] } })
    function Probe() {
      const location = useLocation()
      return <p data-testid="where">{`${location.search}${location.hash}|${JSON.stringify(location.state)}`}</p>
    }

    // When: opened with state plus a search and hash
    render(
      <MemoryRouter initialEntries={[{ pathname: '/routines/r-saved-3', search: '?from=session', hash: '#targets', state: { savedFromSession: '2026-10-09' } }]}>
        <Routes><Route path="/routines/:id" element={<><RoutineEditorPage /><Probe /></>} /></Routes>
      </MemoryRouter>,
    )

    // Then: the state is cleared, the search and hash stay
    await waitFor(() => expect(screen.getByTestId('where')).toHaveTextContent('?from=session#targets|null'))
  })

  it('should_notShowTheNotice_when_theRoutineIsOpenedAgain', async () => {
    // Given
    await putRoutine({ id: 'r-saved-2', version: 1, data: { name: 'Pull Day', archived: false, exercises: [] } })

    // When: opened without state
    renderAt('/routines/r-saved-2')
    await screen.findByDisplayValue('Pull Day')

    // Then: notice is not rendered
    expect(screen.queryByText(/Saved from your session/)).not.toBeInTheDocument()
  })
})

describe('RoutineEditorPage — defaults and labels', () => {
  const GYM = '018f0000-0000-7000-8000-0000000000a1'
  const putPlace = (id: string, name: string) =>
    db.places.put({ id, version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name, archived: false } })

  it('should_selectTheDefaultPlaceAndStayClean_when_openingANewRoutine', async () => {
    // given: one active place, no sessions
    const user = userEvent.setup()
    await putPlace(GYM, 'Gym')

    // when
    renderAt('/routines/new')

    // then: the picker holds the place, and leaving does not ask to discard
    await waitFor(() => expect(screen.getByLabelText('Place')).toHaveValue(GYM))
    await user.click(screen.getByRole('button', { name: 'Back to Today' }))
    expect(await screen.findByText('Routines list')).toBeInTheDocument()
    expect(screen.queryByText('Discard changes?')).not.toBeInTheDocument()
  })

  it('should_saveTheDefaultPlace_when_theNewRoutineIsSavedUntouched', async () => {
    // given
    const user = userEvent.setup()
    await putPlace(GYM, 'Gym')
    renderAt('/routines/new')
    await waitFor(() => expect(screen.getByLabelText('Place')).toHaveValue(GYM))

    // when
    await user.type(screen.getByLabelText('Name'), 'Push Day')
    await user.click(screen.getByRole('button', { name: 'Save' }))

    // then
    await waitFor(() => expect(screen.getByText('Routines list')).toBeInTheDocument())
    expect((await db.routines.toArray())[0]?.data.placeId).toBe(GYM)
  })

  it('should_offerTheUnsavedDraft_when_aNewRoutineWasLeftWithADraft', async () => {
    // given: the draft was written with no place, which differs from the default
    await putPlace(GYM, 'Gym')
    writeRoutineDraft('new', { values: { name: 'Half typed', description: '', placeId: '', archived: false, exercises: [] }, basedOnVersion: null })

    // when
    renderAt('/routines/new')

    // then: the draft wins over the default
    expect(await screen.findByText('Restore unsaved changes?')).toBeInTheDocument()
  })

  it('should_giveTheEmptyExerciseListTheScreenGutter_when_noExerciseIsAdded', async () => {
    // given / when
    renderAt('/routines/new')

    // then
    expect(await screen.findByText('No exercises yet.')).toHaveClass('px-5')
  })

  it('should_offerToAddADescription_when_theDescriptionIsEmpty', async () => {
    // given / when
    renderAt('/routines/new')

    // then
    expect(await screen.findByRole('button', { name: 'Add description' })).toBeInTheDocument()
  })

  it('should_showTheDescriptionBeforeTheEditHint_when_oneIsWritten', async () => {
    // given
    await putRoutine({ id: 'r-desc', version: 1, data: { name: 'Push', description: 'Chest and triceps', exercises: [] } })

    // when
    renderAt('/routines/r-desc')

    // then
    expect(await screen.findByRole('button', { name: 'Chest and triceps · edit description' })).toBeInTheDocument()
  })
})

