import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRef } from 'react'
import { MemoryRouter, useLocation } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import type { SessionRowData } from '../../features/routine/fromSession'
import SaveAsRoutineSheet from './SaveAsRoutineSheet'
import { formatRoutineExerciseFigure } from './SaveAsRoutineSheet'

const PLACE_ID = '018f0000-0000-7000-8000-0000000000p1'
const EXERCISE_ID = '018f0000-0000-7000-8000-0000000000c1'

it('should_keepTheEmptyFigure_when_thereAreNoSetsEvenWithRest', () => {
  expect(formatRoutineExerciseFigure({ targetRestSeconds: 90 })).toBe('—')
  expect(formatRoutineExerciseFigure({ targetSets: 0, targetRestSeconds: 90 })).toBe('—')
})

const testSession: SessionRowData = {
  id: '018f0000-0000-7000-8000-000000000001',
  performedOn: '2026-10-09',
  status: 'COMPLETED',
  placeId: PLACE_ID,
  note: null,
  exercises: [
    {
      id: '018f0000-0000-7000-8000-0000000000e1',
      exerciseId: EXERCISE_ID,
      customName: null,
      orderIndex: 0,
      kind: 'STRENGTH',
      bodyweight: false,
      supersetGroup: null,
      sets: [
        { id: 's1', setIndex: 0, setType: 'WORKING', reps: 7, restSeconds: 150, completed: true },
        { id: 's2', setIndex: 1, setType: 'WORKING', reps: 8, restSeconds: 150, completed: true },
        { id: 's3', setIndex: 2, setType: 'WORKING', reps: 8, restSeconds: 150, completed: true },
      ],
    },
    {
      id: '018f0000-0000-7000-8000-0000000000e2',
      exerciseId: null,
      customName: 'Plank',
      orderIndex: 1,
      kind: 'HOLD',
      bodyweight: true,
      supersetGroup: null,
      sets: [
        { id: 's4', setIndex: 0, setType: 'WORKING', restSeconds: 60, completed: true },
        { id: 's5', setIndex: 1, setType: 'WORKING', restSeconds: 60, completed: true },
      ],
    },
  ],
}

const sessionExercises = testSession.exercises as Record<string, unknown>[]

function LocationProbe() {
  const location = useLocation()
  return (
    <div data-testid="location-probe">
      <span data-testid="pathname">{location.pathname}</span>
      <span data-testid="state">{JSON.stringify(location.state)}</span>
    </div>
  )
}

function renderSheet(session: SessionRowData = testSession, onClose = vi.fn()) {
  const returnFocus = createRef<HTMLElement>()
  return {
    onClose,
    returnFocus,
    ...render(
      <MemoryRouter initialEntries={['/sessions/018f0000-0000-7000-8000-000000000001']}>
        <SaveAsRoutineSheet session={session} returnFocus={returnFocus} onClose={onClose} />
        <LocationProbe />
      </MemoryRouter>,
    ),
  }
}

beforeEach(async () => {
  vi.restoreAllMocks()
  await db.places.clear()
  await db.exercises.clear()
  await db.routines.clear()
  await db.outbox.clear()

  await db.places.put({
    id: PLACE_ID,
    version: 1,
    updatedAt: '2026-10-09T18:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: { name: 'Iron Vault', archived: false },
  })

  await db.exercises.put({
    id: EXERCISE_ID,
    version: 1,
    updatedAt: '2026-10-09T18:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: {
      name: 'Bench press',
      equipment: 'barbell',
      category: 'strength',
      level: 'intermediate',
      primaryMuscles: ['chest'],
      secondaryMuscles: ['triceps'],
      instructions: [],
    },
  })
})

describe('SaveAsRoutineSheet', () => {
  it('should_showEachPerSetRepTarget_when_theRoutinePreviewHasAPyramid', () => {
    expect(formatRoutineExerciseFigure({ targetSets: 3, targetSetReps: ['12', '10', '8'], targetRestSeconds: 90 }))
      .toBe('12 / 10 / 8 · rest 1:30')
  })

  it('should_prefillTheDefaultName_when_opened', () => {
    // Given / When
    renderSheet()

    // Then
    const nameInput = screen.getByLabelText('Name')
    expect(nameInput).toHaveValue('Session of 2026-10-09')
    expect(nameInput).toHaveAttribute('maxLength', '120')
  })

  it('should_listEachExerciseWithItsTargets_when_opened', async () => {
    // Given / When
    renderSheet()

    // Then: exercise display names and eyebrow resolve
    await waitFor(() => {
      expect(screen.getByText(/2 exercises · at Iron Vault/)).toBeInTheDocument()
    })

    expect(screen.getByText('Bench press')).toBeInTheDocument()
    expect(screen.getByText('7 / 8 / 8 · rest 2:30')).toBeInTheDocument()

    expect(screen.getByText('Plank')).toBeInTheDocument()
    expect(screen.getByText('2 sets · rest 1:00')).toBeInTheDocument()
    expect(screen.getByText('bodyweight')).toBeInTheDocument()
  })

  it('should_sayOneExercise_when_theSessionRepeatsNone', async () => {
    // Given: a session with only the bench press
    renderSheet({ ...testSession, placeId: null, exercises: [sessionExercises[0]!] })

    // Then: singular, and no place suffix
    expect(await screen.findByText('1 exercise')).toBeInTheDocument()
  })

  it('should_listExercisesInTheOrderTheyAreSaved_when_theMirrorIsUnordered', async () => {
    // Given: the plank (orderIndex 1) comes first in the mirrored array
    renderSheet({ ...testSession, exercises: [sessionExercises[1]!, sessionExercises[0]!] })

    // Then: the preview follows orderIndex, as routineFromSession saves it
    await screen.findByText('Bench press')
    const rows = screen.getAllByRole('listitem').map((item) => item.textContent)
    expect(rows[0]).toContain('Bench press')
    expect(rows[1]).toContain('Plank')
  })

  it('should_notMarkASuperset_when_itsPartnerIsGone', async () => {
    // Given: the bench press alone in a superset group
    renderSheet({ ...testSession, exercises: [{ ...sessionExercises[0]!, supersetGroup: 'g1' }, sessionExercises[1]!] })

    // Then: no superset rule, as clearDangling drops the group on save
    const bench = (await screen.findByText('Bench press')).closest('li')!
    expect(bench.className).not.toContain('border-l-2')
  })

  it('should_listTheSameExerciseTwice_when_theSessionHasItTwice', async () => {
    // Given: the bench press logged as two separate entries
    const consoleError = vi.spyOn(console, 'error')
    const first = sessionExercises[0]!
    renderSheet({ ...testSession, exercises: [first, { ...first, id: 'e-again', orderIndex: 1 }] })

    // Then: both rows render, without React's duplicate-key warning
    await waitFor(() => expect(screen.getAllByText('Bench press')).toHaveLength(2))
    expect(consoleError.mock.calls.map((call) => call.join(' ')).join('\n')).not.toContain('same key')
  })

  it('should_showTheNameError_and_focusTheField_when_theNameIsBlank', async () => {
    // Given
    const user = userEvent.setup()
    renderSheet()

    const nameInput = screen.getByLabelText('Name')
    await user.clear(nameInput)

    // When
    await user.click(screen.getByRole('button', { name: 'Save routine' }))

    // Then: field error appears, linked with aria-describedby + aria-invalid, focus moves to field
    const error = screen.getByText('Give the routine a name.')
    expect(error).toBeInTheDocument()
    expect(nameInput).toHaveAttribute('aria-invalid', 'true')
    expect(nameInput.getAttribute('aria-describedby')).toContain(error.id)
    expect(nameInput).toHaveFocus()

    // Outbox stays empty
    expect(await db.outbox.count()).toBe(0)
    expect(await db.routines.count()).toBe(0)
  })

  it('should_writeOneRoutine_when_saveIsTappedTwice', async () => {
    // Given
    renderSheet()
    const saveButton = screen.getByRole('button', { name: 'Save routine' })

    // When: tapped twice synchronously in the same tick
    fireEvent.click(saveButton)
    fireEvent.click(saveButton)

    // Then: exactly one routine and one outbox entry are written
    await waitFor(async () => {
      expect(await db.routines.count()).toBe(1)
    })
    expect(await db.outbox.count()).toBe(1)
  })

  it('should_saveTheNameAsJavaWouldStripIt_when_theNoteHasNoBreakSpaces', async () => {
    // Given: Java's strip() keeps U+00A0, so the prefilled name carries it
    renderSheet({ ...testSession, note: ' Push ' })

    // When
    fireEvent.click(screen.getByRole('button', { name: 'Save routine' }))

    // Then: the saved name is the prefilled one, not JS-trimmed
    await waitFor(async () => {
      expect((await db.routines.toArray())[0]?.data.name).toBe(' Push ')
    })
  })

  it('should_openTheEditor_when_savedWithNoNetwork', async () => {
    // Given: offline, fetch would throw
    vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    const fetchMock = vi.fn().mockRejectedValue(new Error('Network offline'))
    vi.stubGlobal('fetch', fetchMock)

    const user = userEvent.setup()
    renderSheet()

    // When
    await user.click(screen.getByRole('button', { name: 'Save routine' }))

    // Then: navigates to /routines/<id> with state.savedFromSession
    await waitFor(() => {
      const pathname = screen.getByTestId('pathname').textContent ?? ''
      expect(pathname).toMatch(/^\/routines\/[0-9a-f-]+$/)
    })

    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}') as {
      savedFromSession: string
    }
    expect(state.savedFromSession).toBe('2026-10-09')
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('should_showTheFailure_and_reenableSave_when_theWriteFails', async () => {
    // Given: Dexie routines write rejects
    vi.spyOn(db.routines, 'put').mockRejectedValueOnce(new Error('Storage failure'))
    const user = userEvent.setup()
    renderSheet()

    // When
    await user.click(screen.getByRole('button', { name: 'Save routine' }))

    // Then: failure notice (role="alert") shown, Save re-enabled
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not save the routine on this phone. Try again.')

    const saveButton = screen.getByRole('button', { name: 'Save routine' })
    expect(saveButton).not.toBeDisabled()
  })
})
