import { createRef } from 'react'
import userEvent from '@testing-library/user-event'
import { render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { db } from '../../db/schema'
import StartSheet from './StartSheet'

const ROUTINE_ID = '018f0000-0000-7000-8000-0000000000r1'

beforeEach(async () => {
  await db.outbox.clear()
  await db.routines.clear()
  await db.workoutSessions.clear()
  await db.places.clear()
  await db.exercises.clear()
  await db.routines.put({
    id: ROUTINE_ID,
    version: 1,
    updatedAt: '2026-10-17T10:00:00Z',
    deletedAt: null,
    clientUpdatedAt: null,
    data: {
      name: 'Pyramid',
      exercises: [{ id: 'e1', exerciseId: 'bench', orderIndex: 0, kind: 'STRENGTH', targetSets: 3,
        targetSetReps: ['12', '10', '8'] }],
    },
  })
})

describe('StartSheet', () => {
  it('should_showTheComposedPerSetRepPlan_when_startingAPyramidRoutine', async () => {
    render(<MemoryRouter><StartSheet routineId={ROUTINE_ID} returnFocus={createRef()} onClose={() => {}} /></MemoryRouter>)
    expect(await screen.findByText('12 / 10 / 8')).toBeInTheDocument()
  })

  it('should_preselectTheLatestSessionsPlace_when_startingAnEmptySession', async () => {
    // given: two active places, and the newest session was at the second
    const put = (id: string, name: string) => db.places.put({ id, version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name, archived: false } })
    await put('p-gym', 'Gym')
    await put('p-home', 'Home')
    await db.workoutSessions.put({ id: 's-old', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { status: 'COMPLETED', performedOn: '2026-10-01', placeId: 'p-gym', exercises: [] } })
    await db.workoutSessions.put({ id: 's-new', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null,
      data: { status: 'COMPLETED', performedOn: '2026-10-09', placeId: 'p-home', exercises: [] } })

    // when
    render(<MemoryRouter><StartSheet routineId={null} returnFocus={createRef()} onClose={() => {}} /></MemoryRouter>)

    // then
    await waitFor(() => expect(screen.getByLabelText('Place')).toHaveValue('p-home'))
  })

  it('should_leaveARoutinesOwnPlaceAlone_when_itHasNone', async () => {
    // given: places exist, but the routine was saved without one
    await db.places.put({ id: 'p-gym', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Gym', archived: false } })

    // when
    render(<MemoryRouter><StartSheet routineId={ROUTINE_ID} returnFocus={createRef()} onClose={() => {}} /></MemoryRouter>)

    // then
    await screen.findByText('12 / 10 / 8')
    expect(screen.getByLabelText('Place')).toHaveValue('')
  })

  it('should_notPresentHistoryRepsAsAPyramid_when_theEntryHasNoRepsTarget', async () => {
    // given: a uniform entry leaves reps to history, and last time was 10, 9, 8
    await db.routines.update(ROUTINE_ID, { 'data.exercises': [{ id: 'e1', exerciseId: 'bench', orderIndex: 0, kind: 'STRENGTH', targetSets: 3 }] })
    await db.workoutSessions.put({ id: 's1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: {
      status: 'COMPLETED', performedOn: '2026-10-16', exercises: [{ id: 'se1', exerciseId: 'bench', orderIndex: 0,
        sets: [10, 9, 8].map((reps, setIndex) => ({ setIndex, setType: 'WORKING', reps, weightKg: 60 })) }],
    } })

    // when
    render(<MemoryRouter><StartSheet routineId={ROUTINE_ID} returnFocus={createRef()} onClose={() => {}} /></MemoryRouter>)

    // then
    expect(await screen.findByText('3 × 10')).toBeInTheDocument()
    expect(screen.queryByText('10 / 9 / 8')).not.toBeInTheDocument()
  })
})

describe('open session guard', () => {
  it.each([true, false])('should_askBeforeStartingAnotherSession_when_routineSelected_%s', async fromRoutine => {
    const lower = '018f0000-0000-7000-8000-0000000000a1'
    const push = '018f0000-0000-7000-8000-0000000000a2'
    await db.routines.bulkPut([lower, push].map((id, i) => ({ id, version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: i ? 'Push day' : 'Lower A', exercises: [] } })))
    await db.workoutSessions.put({ id: 'open', version: 0, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { status: 'DRAFT', routineId: push, exercises: [] } })
    const onClose = vi.fn()
    render(<MemoryRouter><StartSheet routineId={fromRoutine ? lower : null} returnFocus={createRef()} onClose={onClose} /></MemoryRouter>)
    const start = await screen.findByRole('button', { name: fromRoutine ? 'Start Lower A' : 'Start session' })
    await waitFor(() => expect(start).toBeEnabled())
    await userEvent.click(start)
    expect(await screen.findByRole('dialog', { name: 'Push day is still open' })).toBeInTheDocument()
    expect(await db.workoutSessions.count()).toBe(1)
    expect(await db.outbox.count()).toBe(0)
    await userEvent.click(screen.getByRole('button', { name: 'Start anyway' }))
    await waitFor(async () => expect(await db.workoutSessions.count()).toBe(2))
    expect((await db.workoutSessions.get('open'))?.data.status).toBe('DRAFT')
    expect(onClose).toHaveBeenCalledOnce()
  })
})

function Location() { return <p data-testid="location">{useLocation().pathname}</p> }

it('should_resumeTheNewestActiveDraftWithoutWriting_when_anOlderAndDeletedDraftExist', async () => {
  await db.workoutSessions.bulkPut([
    { id: 'old', version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: { status: 'DRAFT', startedAt: '2026-10-20', exercises: [] } },
    { id: 'new', version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: { status: 'DRAFT', startedAt: '2026-10-21', exercises: [] } },
    { id: 'deleted', version: 0, updatedAt: '', deletedAt: '2026-10-23', clientUpdatedAt: null, data: { status: 'DRAFT', startedAt: '2026-10-22', exercises: [] } },
  ])
  const onClose = vi.fn()
  render(<MemoryRouter><Location /><StartSheet routineId={null} returnFocus={createRef()} onClose={onClose} /></MemoryRouter>)
  const button = screen.getByRole('button', { name: 'Start session' })
  await waitFor(() => expect(button).toBeEnabled())
  await userEvent.click(button)
  await userEvent.click(await screen.findByRole('button', { name: 'Resume Session' }))
  await waitFor(() => expect(screen.getByTestId('location')).toHaveTextContent('/sessions/new'))
  expect(await db.workoutSessions.count()).toBe(3)
  expect(await db.outbox.count()).toBe(0)
  expect(onClose).toHaveBeenCalledOnce()
})

it('should_returnToThePreviewWithoutWriting_when_theGuardIsCancelled', async () => {
  await db.workoutSessions.put({ id: 'open', version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null, data: { status: 'DRAFT', exercises: [] } })
  render(<MemoryRouter><StartSheet routineId={null} returnFocus={createRef()} onClose={() => {}} /></MemoryRouter>)
  const button = screen.getByRole('button', { name: 'Start session' })
  await waitFor(() => expect(button).toBeEnabled())
  await userEvent.click(button)
  await userEvent.click(await screen.findByRole('button', { name: 'Cancel' }))
  expect(await screen.findByRole('dialog', { name: 'Start session' })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Start session' })).toBeEnabled()
  expect(await db.workoutSessions.count()).toBe(1)
  expect(await db.outbox.count()).toBe(0)
})
