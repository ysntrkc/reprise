import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { db } from '../db/schema'
import * as historyModule from '../features/session/history'
import * as composition from '../features/session/start'
import RoutinesPage from './RoutinesPage'
import { renderWithQuery } from '../test-utils/query'
import { api } from '../api/instance'

const GYM = '0190a000-0000-7000-8000-000000000001'
const R1 = '0190a000-0000-7000-8000-0000000000a1'
const row = (id: string, data: Record<string, unknown>, version = 2) => ({ id, data, version, updatedAt: '2026-10-09', deletedAt: null, clientUpdatedAt: null })
const routine = () => ({ name: 'Push Day', placeId: GYM, exercises: [
  { id: 'e1', customName: 'Bench', orderIndex: 0, targetSets: 3, targetReps: '8-12', supersetGroup: 'pair' },
  { id: 'e2', customName: 'Hold', orderIndex: 1, kind: 'HOLD', targetSets: 2, targetDurationSeconds: 30, supersetGroup: 'pair' },
] })
const session = (routineId: string, performedOn: string, status = 'COMPLETED') => ({ routineId, performedOn, status, placeId: GYM, startedAt: `${performedOn}T18:02:00Z`, exercises: [] })
const show = () => renderWithQuery(<MemoryRouter><RoutinesPage /></MemoryRouter>)
beforeEach(async () => {
  vi.spyOn(api, 'request').mockResolvedValue({ items: [] })
  await Promise.all([db.routines.clear(), db.workoutSessions.clear(), db.places.clear(), db.exercises.clear(), db.outbox.clear(), db.meta.clear()])
  localStorage.clear()
})
it('orders never-done first, then the oldest latest session, with name ties', async () => {
  await db.routines.bulkPut([row('a', { name: 'Alpha' }), row('b', { name: 'Beta' }), row('c', { name: 'Charlie' }), row('d', { name: 'Delta' })])
  await db.workoutSessions.bulkPut([row('s1', session('a', '2026-10-01')), row('s2', session('a', '2026-10-08')), row('s3', session('b', '2026-10-04', 'DRAFT'))])
  show()
  const buttons = await screen.findAllByRole('button', { name: /Alpha|Beta|Charlie|Delta/ })
  expect(buttons.map(button => button.querySelector('span')?.textContent)).toEqual(['Charlie', 'Delta', 'Beta', 'Alpha'])
  expect(buttons[0]).toHaveTextContent('never done')
  expect(buttons[2]).toHaveTextContent(/last .*days ago/)
})
it('previews targets and supersets without saving, then re-composes at Start', async () => {
  vi.stubEnv('TZ', 'Europe/Istanbul')
  vi.setSystemTime(new Date('2026-12-07T22:00:00Z'))
  const preview = vi.spyOn(composition, 'previewFrom')
  const user = userEvent.setup()
  await db.routines.put(row(R1, routine()))
  await db.places.put(row(GYM, { name: 'Gym' }))
  show()
  await user.click(await screen.findByRole('button', { name: /Push Day/ }))
  expect(await screen.findByRole('dialog', { name: 'Start Push Day' })).toBeInTheDocument()
  expect(await screen.findByText('3 × 8-12')).toBeInTheDocument()
  expect(screen.getByText('2 × 30 s')).toBeInTheDocument()
  expect(screen.getByRole('group', { name: 'Superset' })).toBeInTheDocument()
  expect(screen.getByRole('link', { name: 'Edit' })).toHaveAttribute('href', `/routines/${R1}`)
  const previewDay = (preview.mock.results.at(-1)?.value as ReturnType<typeof composition.previewFrom>).performedOn
  expect(await db.workoutSessions.count()).toBe(0)
  expect(await db.outbox.count()).toBe(0)
  await db.routines.update(R1, { data: { ...routine(), exercises: [] } })
  await waitFor(() => expect(screen.getByRole('button', { name: 'Start Push Day' })).toBeEnabled())
  await user.click(screen.getByRole('button', { name: 'Start Push Day' }))
  await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
  expect((await db.workoutSessions.toArray())[0]?.data).toMatchObject({
    exercises: [], performedOn: '2026-12-08', startedAt: '2026-12-07T22:00:00.000Z',
  })
  expect(previewDay).toBe('2026-12-08')
})
it('traps focus and restores the opener on Close and Escape', async () => {
  const user = userEvent.setup()
  await db.routines.put(row(R1, routine()))
  show()
  const trigger = await screen.findByRole('button', { name: /Push Day/ })
  await user.click(trigger)
  ;(await screen.findByRole('button', { name: 'Start Push Day' })).focus()
  await user.tab()
  expect(await screen.findByRole('button', { name: 'More' })).toHaveFocus()
  await user.click(screen.getByRole('button', { name: 'Close' }))
  expect(trigger).toHaveFocus()
  await user.click(trigger)
  await user.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(trigger).toHaveFocus()
})
it('archives the live version and current fields and can unarchive', async () => {
  const user = userEvent.setup()
  await db.routines.put(row(R1, routine()))
  show()
  await user.click(await screen.findByRole('button', { name: /Push Day/ }))
  await db.routines.update(R1, { version: 7, data: { ...routine(), description: 'Updated elsewhere' } })
  await user.click(await screen.findByRole('button', { name: 'More' }))
  await user.click(screen.getByRole('button', { name: 'Archive' }))
  await waitFor(async () => expect((await db.routines.get(R1))?.data.archived).toBe(true))
  expect((await db.outbox.toArray())[0]).toMatchObject({ baseVersion: 7, payload: { description: 'Updated elsewhere', archived: true } })
  await user.click(screen.getByRole('button', { name: /Show archived \(1\)/ }))
  await user.click(screen.getByRole('button', { name: /Push Day/ }))
  await user.click(await screen.findByRole('button', { name: 'More' }))
  await user.click(screen.getByRole('button', { name: 'Unarchive' }))
  await waitFor(async () => expect((await db.routines.get(R1))?.data.archived).toBe(false))
})
it('shows only the newest live draft and links the last completed session', async () => {
  await db.routines.put(row(R1, { name: 'Push Day' }))
  await db.places.put(row(GYM, { name: 'Gym', archived: true }))
  await db.workoutSessions.bulkPut([row('old', session(R1, '2026-10-01', 'DRAFT')), row('live', session(R1, '2026-10-09', 'DRAFT')), row('deleted', session(R1, '2026-10-10', 'DRAFT')), row('done', { ...session(R1, '2026-10-08'), durationSeconds: 3480 })])
  await db.workoutSessions.update('deleted', { deletedAt: '2026-10-10' })
  show()
  expect(await screen.findByRole('link', { name: 'Resume' })).toHaveAttribute('href', '/sessions/live')
  expect(screen.getByText(/0 of 0 exercises · 0 sets logged/)).toHaveTextContent('Gym')
  expect(screen.getByRole('link', { name: /Last session/ })).toHaveAttribute('href', '/sessions/done')
  expect(screen.getByRole('link', { name: /Last session/ })).toHaveTextContent('58 min')
  expect(screen.getByRole('link', { name: /Last session/ })).toHaveTextContent('0.0 t')
})
it('requires sheet confirmation for an empty session and uses the chosen place', async () => {
  vi.stubEnv('TZ', 'Europe/Istanbul')
  vi.setSystemTime(new Date('2026-12-07T22:00:00Z'))
  const user = userEvent.setup()
  await db.places.put(row(GYM, { name: 'Gym' }))
  show()
  await user.click(await screen.findByRole('button', { name: 'Empty session' }))
  expect(await db.workoutSessions.count()).toBe(0)
  await user.selectOptions(screen.getByLabelText('Place'), GYM)
  await user.click(screen.getByRole('button', { name: 'Start session' }))
  await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
  expect((await db.workoutSessions.toArray())[0]?.data).toMatchObject({
    placeId: GYM, performedOn: '2026-12-08', startedAt: '2026-12-07T22:00:00.000Z',
  })
})

afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllEnvs()
  vi.useRealTimers()
})

it('should_queueOnlyRoutineDraftKeys_when_archivingFromToday', async () => {
  // Given server-owned fields in the mirrored response.
  await db.routines.put(row(R1, { ...routine(), id: R1, version: 2, createdAt: 'then', updatedAt: 'now', originRoutineId: 'source' }))
  show()
  // When archived through the start sheet.
  await userEvent.click(await screen.findByRole('button', { name: /Push Day/ }))
  await userEvent.click(await screen.findByRole('button', { name: 'More' }))
  await userEvent.click(screen.getByRole('button', { name: 'Archive' }))
  await waitFor(async () => expect(await db.outbox.count()).toBe(1))
  // Then only editable fields reach the outbox and mirror.
  const payload = (await db.outbox.toArray())[0]!.payload
  expect(Object.keys(payload as Record<string, unknown>).sort()).toEqual(['archived', 'description', 'exercises', 'name', 'perSetTargets', 'placeId'])
  expect(payload).toMatchObject({ perSetTargets: true })
  const authored = Object.fromEntries(Object.entries(payload as Record<string, unknown>).filter(([key]) => key !== 'perSetTargets'))
  expect((await db.routines.get(R1))?.data).toEqual(authored)
})
it('should_keepPreviewSetIds_when_theSheetMenuRerenders', async () => {
  // Given a composed preview with generated set ids.
  const preview = vi.spyOn(composition, 'previewFrom')
  await db.routines.put(row(R1, routine()))
  show()
  await userEvent.click(await screen.findByRole('button', { name: /Push Day/ }))
  await screen.findByText('3 × 8-12')
  await waitFor(() => expect(screen.getByRole('button', { name: 'Start Push Day' })).toBeEnabled())
  const latestPreview = () => preview.mock.results.at(-1)!.value as ReturnType<typeof composition.previewFrom>
  const before = latestPreview().exercises[0]!.sets.map(set => set.id)
  const count = preview.mock.calls.length
  // When only local menu state changes.
  await userEvent.click(screen.getByRole('button', { name: 'More' }))
  // Then the same preview remains, without recomposition.
  expect(latestPreview().exercises[0]!.sets.map(set => set.id)).toEqual(before)
  expect(preview).toHaveBeenCalledTimes(count)
})
it('should_useSingularNouns_when_theCountIsOne', async () => {
  // Given a routine with one exercise and a live draft with one exercise holding one logged set.
  const set = { id: 's', setIndex: 0, setType: 'WORKING', completed: true, reps: 5, weightKg: 100, repsLabel: null, perSide: false, durationSeconds: null, distanceKm: null, rpm: null, rir: null, rpe: null, restSeconds: null, note: null }
  const squat = { id: 'e1', customName: 'Squat', orderIndex: 0, kind: 'STRENGTH', bodyweight: false, sets: [set] }
  await db.routines.put(row(R1, { name: 'Legs', exercises: [{ id: 'x', customName: 'Squat', orderIndex: 0, targetSets: 3 }] }))
  await db.workoutSessions.put(row('live', { ...session(R1, '2026-10-09', 'DRAFT'), exercises: [squat] }))
  // When Today is rendered.
  show()
  // Then neither card says "1 exercises" or "1 sets".
  expect(await screen.findByRole('button', { name: /Legs/ })).toHaveTextContent(/1 exercise ·/)
  expect(screen.getByText(/1 of 1 exercise · 1 set logged/)).toBeInTheDocument()
})
it('should_showTheDurationFromTheStamps_when_theLastSessionHasNoDurationSeconds', async () => {
  // Given a completed session two minutes long that the server has not timed yet.
  await db.workoutSessions.put(row('done', { ...session(R1, '2026-10-08'), startedAt: '2026-10-08T18:00:00Z', completedAt: '2026-10-08T18:02:00Z', durationSeconds: null }))
  // When Today is rendered.
  show()
  // Then the card reads the stamps like History does.
  expect(await screen.findByRole('link', { name: /Last session/ })).toHaveTextContent('moved in 2 min')
})
it('should_hideShowArchived_when_nothingIsArchived', async () => {
  // Given a single live routine.
  await db.routines.put(row(R1, { name: 'Push Day' }))
  // When Today is rendered.
  show()
  // Then there is nothing to reveal.
  await screen.findByRole('button', { name: /Push Day/ })
  expect(screen.queryByRole('button', { name: /archived/i })).not.toBeInTheDocument()
})
it('should_keepHideArchived_when_theLastArchivedRoutineIsUnarchived', async () => {
  // Given one archived routine, revealed.
  const user = userEvent.setup()
  await db.routines.put(row(R1, { ...routine(), archived: true }))
  show()
  await user.click(await screen.findByRole('button', { name: /Show archived \(1\)/ }))
  // When it is unarchived from the start sheet.
  await user.click(await screen.findByRole('button', { name: /Push Day/ }))
  await user.click(await screen.findByRole('button', { name: 'More' }))
  await user.click(screen.getByRole('button', { name: 'Unarchive' }))
  // Then the toggle stays, offering to hide the now-empty section.
  await waitFor(async () => expect((await db.routines.get(R1))?.data.archived).toBe(false))
  expect(await screen.findByRole('button', { name: 'Hide archived' })).toBeInTheDocument()
})
it('should_useTheLocalDay_when_todayIsJustAfterPositiveOffsetMidnight', async () => {
  // Given local midnight in UTC+3, while UTC is still yesterday.
  vi.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-10-09T00:15:00+03:00'))
  vi.spyOn(Date.prototype, 'getFullYear').mockReturnValue(2026)
  vi.spyOn(Date.prototype, 'getMonth').mockReturnValue(9)
  vi.spyOn(Date.prototype, 'getDate').mockReturnValue(9)
  await db.routines.put(row(R1, routine()))
  await db.workoutSessions.put(row('done', session(R1, '2026-10-08')))
  // When Today is rendered.
  show()
  // Then yesterday remains yesterday in the user's calendar.
  expect(await screen.findByRole('button', { name: /Push Day/ })).toHaveTextContent('last yesterday')
})

it('should_readRoutineHistoryOnce_when_sortingManyRoutines', async () => {
  // Given many routines and history entries with observable routine-id reads.
  const original = historyModule.toHistory
  let reads = 0
  vi.spyOn(historyModule, 'toHistory').mockImplementation(rows => {
    reads = 0
    const history = original(rows)
    for (const entry of history.entries) {
      const id = entry.draft.routineId
      Object.defineProperty(entry.draft, 'routineId', { get: () => { reads++; return id } })
    }
    return history
  })
  await db.routines.bulkPut(Array.from({ length: 20 }, (_, i) => row(`r${i}`, { name: `Routine ${i}` })))
  await db.workoutSessions.bulkPut(Array.from({ length: 20 }, (_, i) => row(`s${i}`, session(`r${i}`, '2026-10-01'))))
  // When the list sorts and renders its dates.
  show()
  await screen.findByRole('button', { name: /Routine 19/ })
  // Then the latest-days index scans once, plus the last-session label lookup.
  expect(reads).toBeLessThanOrEqual(22)
})
