import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createRef } from 'react'
import { MemoryRouter, useLocation } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db, type MirroredRow } from '../../db/schema'
import { readRoutineDraft, writeRoutineDraft } from '../../features/routine/draft'
import type { SessionRowData } from '../../features/routine/fromSession'
import { createRoutine } from '../../features/routine/writes'
import UpdateRoutineSheet from './UpdateRoutineSheet'

const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000b1'
const BENCH = '018f0000-0000-7000-8000-0000000000c1'

const working = (reps: number, restSeconds = 90) => ({ setType: 'WORKING', reps, restSeconds, completed: true })

const session = (exercises: Record<string, unknown>[], extra: Record<string, unknown> = {}): SessionRowData => ({
  id: '018f0000-0000-7000-8000-000000000001', performedOn: '2026-10-09', status: 'COMPLETED',
  routineId: ROUTINE_ID, startedAt: '2026-10-09T17:00:00Z', completedAt: '2026-10-09T18:00:00Z', exercises, ...extra,
})

const routineRow = (overrides: Partial<MirroredRow> = {}): MirroredRow => ({
  id: ROUTINE_ID, version: 4, updatedAt: '2026-10-01T10:00:00Z', deletedAt: null, clientUpdatedAt: '2026-10-01T10:00:00Z',
  data: {
    id: ROUTINE_ID, name: 'Push A', placeId: 'p1',
    exercises: [
      { id: 'a', exerciseId: BENCH, orderIndex: 0, kind: 'STRENGTH', targetSets: 3, targetReps: '6-8', targetRestSeconds: 150 },
      { id: 'b', customName: 'Dips', orderIndex: 1, kind: 'STRENGTH', targetSets: 3, targetReps: '10' },
    ],
  },
  ...overrides,
})

const changedSession = session([
  { exerciseId: BENCH, orderIndex: 0, sets: [working(8), working(8), working(7), working(6)] },
  { customName: 'Face pull', orderIndex: 1, sets: [working(15, 60), working(12, 60), working(12, 60)] },
])

function LocationProbe() {
  const location = useLocation()
  return <span data-testid="location">{location.pathname} {JSON.stringify(location.state)}</span>
}

function renderSheet(sessionData: SessionRowData = changedSession, routine: MirroredRow = routineRow(), onClose = vi.fn()) {
  render(
    <MemoryRouter initialEntries={['/sessions/s1']}>
      <UpdateRoutineSheet session={sessionData} routine={routine} returnFocus={createRef<HTMLElement>()} onClose={onClose} />
      <LocationProbe />
    </MemoryRouter>,
  )
  return { onClose }
}

beforeEach(async () => {
  vi.restoreAllMocks()
  window.localStorage.clear()
  await db.routines.clear()
  await db.outbox.clear()
  await db.exercises.clear()
  await db.exercises.put({
    id: BENCH, version: 1, updatedAt: '2026-10-01T00:00:00Z', deletedAt: null, clientUpdatedAt: null,
    data: { name: 'Bench press', equipment: 'barbell', primaryMuscles: ['chest'], secondaryMuscles: [], instructions: [] },
  })
  await db.routines.put(routineRow())
})

describe('UpdateRoutineSheet', () => {
  it('should_showTheRoutineAfterTheUpdate_when_opened', async () => {
    // Given / When
    renderSheet()

    // Then
    const dialog = screen.getByRole('dialog', { name: 'Update Push A' })
    expect(within(dialog).getByText('Push A after the update · 2 exercises')).toBeInTheDocument()
    expect(await within(dialog).findByText('Bench press')).toBeInTheDocument()
    expect(within(dialog).getByText('sets 3 → 4')).toBeInTheDocument()
    expect(within(dialog).getByText('4 × 6–8 · rest 2:30')).toBeInTheDocument()
    expect(within(dialog).getByText('Face pull')).toBeInTheDocument()
    expect(within(dialog).getByText('New')).toBeInTheDocument()
    expect(within(dialog).getByText('15 / 12 / 12 · rest 1:00')).toBeInTheDocument()
    expect(within(dialog).getByText('Removed')).toBeInTheDocument()
    expect(within(dialog).getByText('Dips')).toBeInTheDocument()
    expect(within(dialog).getByText(/The order, supersets and number of sets follow this session\. Reps, times, rest, starting weights and notes stay as they are in Push A; a new exercise takes them from this session\. Weights are not written: your next session takes them from your history, as it does now\./)).toBeInTheDocument()
    expect(screen.queryByText(/was changed after this session started/)).not.toBeInTheDocument()
    expect(screen.queryByText(/unsaved edits/)).not.toBeInTheDocument()
  })

  it('should_warn_when_routineChangedAfterTheSessionStarted', () => {
    // Given
    renderSheet(changedSession, routineRow({ updatedAt: '2026-10-09T17:30:00Z' }))

    // Then
    expect(screen.getByText('Push A was changed after this session started. Updating replaces its exercise list with this session’s.')).toBeInTheDocument()
  })

  it('should_warn_when_anUnsavedEditorDraftExists', () => {
    // Given
    writeRoutineDraft(ROUTINE_ID, { basedOnVersion: 4, values: { name: 'Push A (edited)', exercises: [] } })

    // When
    renderSheet()

    // Then
    expect(screen.getByText('You have unsaved edits to Push A from the routine editor. Updating discards them.')).toBeInTheDocument()
  })

  it('should_offerCloseOnly_when_theSessionFollowedTheRoutine', () => {
    // Given
    const same = session([
      { exerciseId: BENCH, orderIndex: 0, sets: [working(8), working(8), working(7)] },
      { customName: 'Dips', orderIndex: 1, sets: [working(10), working(10), working(10)] },
    ])

    // When
    renderSheet(same)

    // Then
    expect(screen.getByText('This session followed Push A exactly. There is nothing to update.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Update routine' })).not.toBeInTheDocument()
    expect(screen.queryByText('Removed')).not.toBeInTheDocument()
    expect(within(screen.getByRole('dialog')).getAllByRole('button', { name: 'Close' }).length).toBeGreaterThan(0)
  })

  it('should_notWarnAboutLaterChanges_when_thereIsNothingToUpdate', () => {
    // Given: the routine was already updated from this session, so its last change is after the start
    const same = session([
      { exerciseId: BENCH, orderIndex: 0, sets: [working(8), working(8), working(7)] },
      { customName: 'Dips', orderIndex: 1, sets: [working(10), working(10), working(10)] },
    ])

    // When
    renderSheet(same, routineRow({ clientUpdatedAt: '2026-10-09T18:05:00Z' }))

    // Then
    expect(screen.getByText('This session followed Push A exactly. There is nothing to update.')).toBeInTheDocument()
    expect(screen.queryByText(/was changed after this session started/)).not.toBeInTheDocument()
  })

  it('should_offerCloseOnly_when_theSessionHasNoExercises', () => {
    // Given / When
    renderSheet(session([]))

    // Then
    expect(screen.getByText('This session has no exercises, so it cannot update Push A.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Update routine' })).not.toBeInTheDocument()
  })

  it('should_queueOneRoutineUpdate_when_updateIsPressedTwice', async () => {
    // Given
    const user = userEvent.setup()
    renderSheet()
    const update = screen.getByRole('button', { name: 'Update routine' })

    // When
    await user.dblClick(update)

    // Then
    await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent(`/routines/${ROUTINE_ID}`))
    const outbox = await db.outbox.toArray()
    expect(outbox).toHaveLength(1)
    expect(outbox[0]).toMatchObject({ entityType: 'ROUTINE', entityId: ROUTINE_ID, operation: 'UPSERT', baseVersion: 4 })
    const payload = outbox[0]!.payload as { name: string; placeId: string; exercises: { id: string; targetSets?: number; targetReps?: string }[] }
    expect(payload.name).toBe('Push A')
    expect(payload.placeId).toBe('p1')
    expect(payload.exercises.map((e) => e.id)[0]).toBe('a')
    expect(payload.exercises[0]).toMatchObject({ targetSets: 4, targetReps: '6-8' })
    expect(payload.exercises[1]).toMatchObject({ customName: 'Face pull', targetSetReps: ['15', '12', '12'] })
    expect((await db.routines.get(ROUTINE_ID))?.data.exercises).toHaveLength(2)
    expect(screen.getByTestId('location')).toHaveTextContent('{"updatedFromSession":"2026-10-09"}')
  })

  it('should_sendTheSnapshotVersion_when_aPullLandsWhileOpen', async () => {
    // Given: the sheet was opened on version 4
    const user = userEvent.setup()
    renderSheet()

    // When: a pull brings version 5 before Update is pressed
    await db.routines.put(routineRow({ version: 5 }))
    await user.click(screen.getByRole('button', { name: 'Update routine' }))

    // Then: the update asserts the version the user was shown
    await waitFor(async () => expect(await db.outbox.count()).toBe(1))
    expect((await db.outbox.toArray())[0]?.baseVersion).toBe(4)
  })

  it('should_keepCreateBaseVersion_when_routineNeverSynced', async () => {
    // Given: a routine created on this phone and still waiting to send
    const user = userEvent.setup()
    await db.routines.clear()
    const id = await createRoutine(db, { name: 'Push A', exercises: [
      { id: 'a', exerciseId: BENCH, orderIndex: 0, supersetGroup: null, targetSets: 3, targetReps: '6-8' },
    ] }, '2026-10-01T10:00:00Z')
    const local = (await db.routines.get(id))!
    renderSheet(session([{ exerciseId: BENCH, orderIndex: 0, sets: [working(8), working(8), working(8), working(8)] }],
      { routineId: id }), local)

    // When
    await user.click(screen.getByRole('button', { name: 'Update routine' }))

    // Then: still one create, now carrying four sets
    await waitFor(async () => expect((await db.outbox.toArray())[0]?.payload).toMatchObject({ exercises: [{ targetSets: 4 }] }))
    const outbox = await db.outbox.toArray()
    expect(outbox).toHaveLength(1)
    expect(outbox[0]?.baseVersion).toBeNull()
  })

  it('should_clearTheEditorDraft_when_updateSucceeds', async () => {
    // Given
    const user = userEvent.setup()
    writeRoutineDraft(ROUTINE_ID, { basedOnVersion: 4, values: { name: 'Push A (edited)', exercises: [] } })
    renderSheet()

    // When
    await user.click(screen.getByRole('button', { name: 'Update routine' }))

    // Then
    await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent(`/routines/${ROUTINE_ID}`))
    expect(readRoutineDraft(ROUTINE_ID)).toBeNull()
  })

  it('should_showAnAlertAndAllowRetry_when_theWriteFails', async () => {
    // Given
    const user = userEvent.setup()
    vi.spyOn(db.routines, 'put').mockRejectedValueOnce(new Error('Storage failure'))
    renderSheet()

    // When
    await user.click(screen.getByRole('button', { name: 'Update routine' }))

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not update the routine on this phone. Try again.')
    expect(screen.getByRole('button', { name: 'Update routine' })).toBeEnabled()
    expect(screen.getByTestId('location')).toHaveTextContent('/sessions/s1')
  })

  it('should_close_when_cancelIsPressed', async () => {
    // Given
    const user = userEvent.setup()
    const { onClose } = renderSheet()

    // When
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    // Then
    expect(onClose).toHaveBeenCalled()
  })
})
