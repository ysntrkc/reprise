import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { ProblemError } from '../../api/problem'
import { db } from '../../db/schema'
import { api } from '../../api/instance'
import { pullAfterWrite } from '../../db/sync'
import { INCOMING_SHARES_KEY } from './queries'
import type { SharedRoutine } from './api'
import SharedWithYou from './SharedWithYou'
import SharedRoutinePreview from './SharedRoutinePreview'

const { request, pull, log } = vi.hoisted(() => ({ request: vi.fn(), pull: vi.fn(), log: [] as string[] }))
vi.mock('../../api/instance', () => ({ api: { request } }))
vi.mock('../../db/sync', () => ({ pullAfterWrite: pull }))
const incoming = { id: 's1', routineName: 'Push A', sharedBy: { displayName: 'Alex' }, exerciseCount: 3 }
const routine: SharedRoutine = {
  routineName: 'Push A', sharedBy: { displayName: 'Alex' }, description: 'Strength and control.',
  exercises: [
    { name: 'Bench press', kind: 'STRENGTH', targetSets: 3, targetReps: '8', targetRestSeconds: 120, note: 'Pause briefly.' },
    { name: 'Incline press', kind: 'STRENGTH', targetSets: 3, targetReps: '8–12', targetRestSeconds: 90, supersetGroup: 'g1' },
    { name: 'Dead bug', kind: 'HOLD', bodyweight: true, targetSets: 3, targetDurationSeconds: 30, targetRestSeconds: 60, supersetGroup: 'g1' },
  ],
}
function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}
function Destination() {
  const location = useLocation()
  log.push(`navigate:${location.pathname}`)
  return <p>Added routine</p>
}
function show() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(<QueryClientProvider client={client}><MemoryRouter><Routes>
    <Route path="/" element={<SharedWithYou />} />
    <Route path="/routines/:id" element={<Destination />} />
  </Routes></MemoryRouter></QueryClientProvider>)
  return { ...view, client }
}
async function open() {
  const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: /Push A/ }))
  const dialog = await screen.findByRole('dialog', { name: 'Shared with you' })
  await within(dialog).findByText('1 · Bench press')
  return { user, dialog }
}
beforeEach(() => {
  setOnline(true)
  log.length = 0
  request.mockReset()
  pull.mockReset().mockImplementation(() => { log.push('pull'); return Promise.resolve() })
  request.mockImplementation((path: string) => {
    if (path.includes('/incoming?')) return Promise.resolve({ items: [incoming] })
    if (path.endsWith('/accept')) { log.push('accept'); return Promise.resolve({ routineId: 'r2' }) }
    if (path.endsWith('/decline')) return Promise.resolve(undefined)
    return Promise.resolve(routine)
  })
})
afterEach(() => { setOnline(true); vi.restoreAllMocks() })

it('should_hideOfflineEvenWithCachedShares', async () => {
  const { client } = show()
  await screen.findByText('From Alex · 3 exercises')
  act(() => setOnline(false))
  expect(screen.queryByText('Shared with you')).not.toBeInTheDocument()
  expect(client.getQueryData(INCOMING_SHARES_KEY)).toEqual([incoming])
})
it('should_notFetchOnAnOfflineLaunch', async () => {
  setOnline(false)
  show()
  await act(async () => {})
  expect(screen.queryByText('Shared with you')).not.toBeInTheDocument()
  expect(request).not.toHaveBeenCalled()
})
it('should_hideWhenEmpty', async () => {
  request.mockResolvedValue({ items: [] })
  const { client } = show()
  await waitFor(() => expect(client.getQueryData(INCOMING_SHARES_KEY)).toEqual([]))
  expect(screen.queryByText('Shared with you')).not.toBeInTheDocument()
})
it('should_showSenderCountAndFetchPreviewUnderTheRequiredKey', async () => {
  const { client } = show()
  expect(await screen.findByText('From Alex · 3 exercises')).toBeInTheDocument()
  const { dialog } = await open()
  expect(client.getQueryData(['routine-shares', 'preview', 's1'])).toEqual(routine)
  expect(within(dialog).getByText('You get your own copy. Later edits to Alex’s routine do not change it.')).toBeInTheDocument()
  expect(within(dialog).getByRole('button', { name: 'Close' })).toHaveFocus()
})
it.each([false, true])('should_acceptThenPullThenInvalidateThenNavigateWhenPullRejects=%s', async rejects => {
  if (rejects) pull.mockImplementation(() => { log.push('pull'); return Promise.reject(new Error('Sync failed')) })
  const { client } = show()
  const invalidate = vi.spyOn(client, 'invalidateQueries').mockImplementation(() => { log.push('invalidate'); return Promise.resolve() })
  const { user, dialog } = await open()
  await user.click(within(dialog).getByRole('button', { name: 'Add to my routines' }))
  expect(await screen.findByText('Added routine')).toBeInTheDocument()
  expect(log).toEqual(['accept', 'pull', 'invalidate', 'navigate:/routines/r2'])
  expect(request).toHaveBeenCalledWith('/routine-shares/s1/accept', { method: 'POST' })
  expect(pullAfterWrite).toHaveBeenCalledWith(db, api)
  expect(invalidate).toHaveBeenCalledWith({ queryKey: INCOMING_SHARES_KEY })
})
it('should_declineAndRemoveTheCardAfterRefetch', async () => {
  let declined = false
  request.mockImplementation((path: string) => {
    if (path.endsWith('/decline')) { declined = true; return Promise.resolve(undefined) }
    if (path.includes('/incoming?')) return Promise.resolve({ items: declined ? [] : [incoming] })
    return Promise.resolve(routine)
  })
  show()
  const { user, dialog } = await open()
  await user.click(within(dialog).getByRole('button', { name: 'Decline' }))
  await waitFor(() => expect(screen.queryByText('Shared with you')).not.toBeInTheDocument())
  expect(request).toHaveBeenCalledWith('/routine-shares/s1/decline', { method: 'POST' })
  expect(pull).not.toHaveBeenCalled()
})
it('should_keepPreviewAndShowProblemDetailWhenAcceptFails', async () => {
  show()
  const { user, dialog } = await open()
  request.mockRejectedValueOnce(new ProblemError({ status: 422, title: 'Refused', detail: 'Cannot add this routine.', errors: [] }))
  await user.click(within(dialog).getByRole('button', { name: 'Add to my routines' }))
  expect(await within(dialog).findByRole('alert')).toHaveTextContent('Cannot add this routine.')
  expect(within(dialog).getByText('1 · Bench press')).toBeInTheDocument()
  expect(pull).not.toHaveBeenCalled()
})
it('should_disableBothActionsWhenTheConnectionDropsInTheSheet', async () => {
  show()
  const { dialog } = await open()
  act(() => setOnline(false))
  expect(within(dialog).getByRole('button', { name: 'Decline' })).toBeDisabled()
  expect(within(dialog).getByRole('button', { name: 'Add to my routines' })).toBeDisabled()
})
it('should_renderReusablePreviewWithOrderKindsTargetsNotesAndSupersetGrouping', () => {
  render(<SharedRoutinePreview routine={routine} />)
  expect(screen.getAllByRole('listitem').map(row => row.querySelector('b')?.textContent)).toEqual(['1 · Bench press', '2 · Incline press', '3 · Dead bug'])
  expect(screen.getByText('Strength · 3 × 8 reps · rest 120 s')).toBeInTheDocument()
  expect(screen.getByText('Strength · 3 × 8–12 reps · rest 90 s')).toBeInTheDocument()
  expect(screen.getByText('Hold · bodyweight · 3 × 30 s · rest 60 s')).toBeInTheDocument()
  expect(screen.getByText('Pause briefly.')).toBeInTheDocument()
  expect(screen.getByText('Superset · 2 + 3')).toBeInTheDocument()
  expect(screen.getByText('Strength and control.')).toBeInTheDocument()
})
it('should_renderCardioAndSetsWithoutTargetsAndIgnorePrivateFields', () => {
  const payload = { ...routine, placeId: 'Private gym', history: 'Private history', exercises: [
    { name: 'Run', kind: 'CARDIO' as const, targetDurationSeconds: 600, targetRestSeconds: 0, targetWeightKg: 999 },
    { name: 'Squat', kind: 'STRENGTH' as const, targetSets: 3 },
  ] }
  render(<SharedRoutinePreview routine={payload} />)
  expect(screen.getByText('Cardio · 600 s · rest 0 s')).toBeInTheDocument()
  expect(screen.getByText('Strength · 3 sets')).toBeInTheDocument()
  expect(screen.queryByText(/Private gym|Private history|999/)).not.toBeInTheDocument()
})
it('should_useSingularNouns_when_theSharedRoutineHasOneExerciseAndOneSet', async () => {
  render(<SharedRoutinePreview routine={{ ...routine, exercises: [{ name: 'Squat', kind: 'STRENGTH', targetSets: 1 }] }} />)
  expect(screen.getByText('From Alex · 1 exercise')).toBeInTheDocument()
  expect(screen.getByText('Strength · 1 set')).toBeInTheDocument()
  cleanup()
  request.mockImplementation((path: string) => Promise.resolve(path.includes('/incoming?') ? { items: [{ ...incoming, exerciseCount: 1 }] } : routine))
  show()
  expect(await screen.findByText('From Alex · 1 exercise')).toBeInTheDocument()
})
it('should_renderEachPerSetRepTarget_when_theSharedRoutineHasAPyramid', () => {
  render(<SharedRoutinePreview routine={{ ...routine, exercises: [
    { name: 'Bench press', kind: 'STRENGTH', targetSets: 3, targetSetReps: ['12', '10', '8'] },
  ] }} />)
  expect(screen.getByText('Strength · 12 / 10 / 8 reps')).toBeInTheDocument()
})
it.each([
  ['accept', false], ['accept', true], ['decline', false], ['decline', true],
] as const)('should_keepTheSameSheetWhile%sIsPendingAndRejects=%s', async (action, rejects) => {
  const second = { ...incoming, id: 's2', routineName: 'Pull B' }
  let resolve!: (value: unknown) => void
  let reject!: (reason: Error) => void
  let answered = false
  const response = new Promise<unknown>((done, fail) => { resolve = done; reject = fail })
  request.mockImplementation((path: string) => {
    if (path.endsWith(`/${action}`)) return response
    if (path.includes('/incoming?')) return Promise.resolve({ items: answered ? [second] : [incoming, second] })
    return Promise.resolve(path.endsWith('/s2') ? { ...routine, routineName: 'Pull B' } : routine)
  })
  show()
  const { user, dialog } = await open()
  await user.click(within(dialog).getByRole('button', { name: action === 'accept' ? 'Add to my routines' : 'Decline' }))
  await user.click(within(dialog).getByRole('button', { name: 'Close' }))
  expect(screen.getByRole('dialog', { name: 'Shared with you' })).toBe(dialog)
  expect(within(dialog).getByRole('button', { name: 'Close' })).toHaveAttribute('aria-disabled', 'true')
  fireEvent.keyDown(dialog, { key: 'Escape' })
  expect(screen.getByRole('dialog', { name: 'Shared with you' })).toBe(dialog)
  await user.click(dialog.parentElement!)
  expect(screen.getByRole('dialog', { name: 'Shared with you' })).toBe(dialog)
  const otherCard = screen.getByRole('button', { name: /Pull B/ })
  expect(otherCard).toBeDisabled()
  await user.click(otherCard)
  expect(within(dialog).getByRole('heading', { name: 'Push A' })).toBeInTheDocument()
  expect(request).not.toHaveBeenCalledWith('/routine-shares/s2')

  act(() => {
    if (rejects) reject(new Error('Response failed.'))
    else { answered = true; resolve(action === 'accept' ? { routineId: 'r2' } : undefined) }
  })
  if (rejects) {
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('Response failed.')
    expect(within(dialog).getByRole('button', { name: 'Close' })).toBeEnabled()
    expect(otherCard).toBeEnabled()
    await user.click(within(dialog).getByRole('button', { name: 'Close' }))
    await user.click(otherCard)
    const next = screen.getByRole('dialog', { name: 'Shared with you' })
    expect(await within(next).findByRole('heading', { name: 'Pull B' })).toBeInTheDocument()
    expect(within(next).queryByRole('alert')).not.toBeInTheDocument()
  } else if (action === 'accept') {
    expect(await screen.findByText('Added routine')).toBeInTheDocument()
    expect(log).toEqual(['pull', 'navigate:/routines/r2'])
  } else {
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(screen.queryByRole('button', { name: /Push A/ })).not.toBeInTheDocument()
    expect(otherCard).toBeEnabled()
  }
})

it.each(['accept', 'decline'] as const)('should_moveFocusToCloseAndTrapTabWhen%sBecomesPending', async action => {
  let resolve!: (value: unknown) => void
  const response = new Promise<unknown>(done => { resolve = done })
  request.mockImplementation((path: string) => {
    if (path.endsWith(`/${action}`)) return response
    return Promise.resolve(path.includes('/incoming?') ? { items: [incoming] } : routine)
  })
  show()
  const { user, dialog } = await open()
  await user.click(within(dialog).getByRole('button', { name: action === 'accept' ? 'Add to my routines' : 'Decline' }))
  const close = within(dialog).getByRole('button', { name: 'Close' })
  expect(close).toHaveFocus()
  expect(close).toBeEnabled()
  expect(close).toHaveAttribute('aria-disabled', 'true')
  await user.tab()
  expect(close).toHaveFocus()
  await user.tab({ shift: true })
  expect(close).toHaveFocus()
  await user.click(close)
  expect(screen.getByRole('dialog', { name: 'Shared with you' })).toBe(dialog)
  act(() => resolve(action === 'accept' ? { routineId: 'r2' } : undefined))
  if (action === 'accept') expect(await screen.findByText('Added routine')).toBeInTheDocument()
  else await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
})

it.each(['Add to my routines', 'Decline'])('should_removeDeadShareAndKeepInlineError_when_%sReturns404', async action => {
  let unavailable = false
  request.mockImplementation((path: string) => {
    if (path.endsWith('/accept') || path.endsWith('/decline')) {
      unavailable = true
      return Promise.reject(new ProblemError({ status: 404, title: 'Unavailable', code: 'SHARE_NOT_AVAILABLE', detail: 'Share is no longer available.', errors: [] }))
    }
    if (path.includes('/incoming?')) return Promise.resolve({ items: unavailable ? [] : [incoming] })
    return Promise.resolve(routine)
  })
  const { client } = show()
  const { user, dialog } = await open()
  await user.click(within(dialog).getByRole('button', { name: action }))
  expect(await within(dialog).findByRole('alert')).toHaveTextContent('Share is no longer available.')
  await waitFor(() => expect(client.getQueryData(INCOMING_SHARES_KEY)).toEqual([]))
  expect(screen.queryByRole('button', { name: /Push A/ })).not.toBeInTheDocument()
  expect(pull).not.toHaveBeenCalled()
})

it('should_disableRetriesForThePreviewEvenWhenTheClientRetries', async () => {
  const { client } = show()
  client.setDefaultOptions({ queries: { retry: 3 } })
  request.mockImplementation((path: string) => path.includes('/incoming?')
    ? Promise.resolve({ items: [incoming] })
    : Promise.reject(new ProblemError({ status: 404, title: 'Unavailable', detail: 'Share expired.', errors: [] })))
  const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: /Push A/ }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Share expired.')
  expect(client.getQueryCache().find({ queryKey: ['routine-shares', 'preview', 's1'] })?.options.retry).toBe(false)
})
