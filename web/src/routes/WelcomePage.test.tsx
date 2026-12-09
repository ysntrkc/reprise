import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Routes, Route } from 'react-router'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { db, SYNC_META_KEY } from '../db/schema'
import { api } from '../api/instance'
import { readWeightUnit, setWeightUnit } from '../theme/preferences'
import * as placeWrites from '../features/place/writes'
import * as sessionWrites from '../features/session/writes'
import RoutinesPage from './RoutinesPage'
import WelcomePage from './WelcomePage'
import { renderWithQuery } from '../test-utils/query'

const navigate = vi.fn()
vi.mock('react-router', async (original) => ({ ...await original<typeof import('react-router')>(), useNavigate: () => navigate }))
const PLACE = '018f0000-0000-7000-8000-0000000000c1'
beforeEach(async () => {
  localStorage.clear(); setWeightUnit('kg'); navigate.mockClear()
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  window.dispatchEvent(new Event('online'))
  await Promise.all([db.places.clear(), db.workoutSessions.clear(), db.outbox.clear()])
  await db.places.put({ id: PLACE, version: 3, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
    data: { name: 'Gym', mode: 'DESCRIBED', equipment: [] } })
})
afterEach(() => vi.restoreAllMocks())
const show = () => render(<MemoryRouter><WelcomePage /></MemoryRouter>)

it.each([['Build a routine', '/routines/new'], ['Skip', '/routines']])('should_applyChangesBeforeLeaving_when_%s', async (action, destination) => {
  const request = vi.spyOn(api, 'request').mockResolvedValue({})
  show()
  const place = await screen.findByRole('textbox', { name: 'Where do you train most?' })
  expect(place).toHaveAttribute('maxlength', '60')
  await userEvent.clear(place); await userEvent.type(place, 'Iron Vault')
  await userEvent.click(screen.getByRole('button', { name: 'Pounds' }))
  expect(request).not.toHaveBeenCalled()
  await userEvent.click(screen.getByRole('button', { name: action }))
  await waitFor(() => expect(navigate).toHaveBeenCalledWith(destination))
  expect(readWeightUnit()).toBe('lb')
  expect(request).toHaveBeenCalledWith('/users/me', { method: 'PATCH', body: '{"unitSystem":"IMPERIAL"}' })
  expect((await db.places.get(PLACE))?.data).toMatchObject({ name: 'Iron Vault', mode: 'DESCRIBED', equipment: [] })
  expect((await db.outbox.toArray())[0]).toMatchObject({ entityType: 'PLACE', baseVersion: 3, payload: { name: 'Iron Vault' } })
  expect(localStorage.getItem('reprise.welcome.done')).toBe('true')
})

it('should_startAnOfflineBlankAtTheSeededPlace_when_chosen', async () => {
  Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
  window.dispatchEvent(new Event('offline'))
  setWeightUnit('lb'); const request = vi.spyOn(api, 'request')
  show()
  await screen.findByRole('textbox', { name: 'Where do you train most?' })
  expect(screen.getByRole('button', { name: 'Pounds' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getByRole('button', { name: 'Kilograms' })).toBeDisabled()
  expect(screen.getByText('Needs a connection')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Start an empty session' }))
  await waitFor(() => expect(navigate).toHaveBeenCalled())
  const [session] = await db.workoutSessions.toArray()
  expect(session?.data).toMatchObject({ placeId: PLACE, exercises: [], status: 'DRAFT' })
  expect(request).not.toHaveBeenCalled()
  expect(localStorage.getItem('reprise.welcome.done')).toBe('true')
})

it('should_keepGym_when_theNameIsBlank', async () => {
  show(); await userEvent.clear(await screen.findByRole('textbox', { name: 'Where do you train most?' }))
  await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
  await waitFor(() => expect(navigate).toHaveBeenCalled())
  expect((await db.places.get(PLACE))?.data.name).toBe('Gym')
  expect(await db.outbox.count()).toBe(0)
})

it('should_hideThePlaceField_when_GymIsAbsent', async () => {
  await db.places.clear(); show()
  await waitFor(() => expect(screen.getByRole('button', { name: 'Skip' })).toBeEnabled())
  expect(screen.queryByRole('textbox')).not.toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Start an empty session' }))
  await waitFor(async () => expect(await db.workoutSessions.count()).toBe(1))
  expect((await db.workoutSessions.toArray())[0]?.data.placeId).toBeNull()
})

it('should_stayAndAnnounceFailure_withoutMarkingDone_when_theUnitWriteFails', async () => {
  vi.spyOn(api, 'request').mockRejectedValue(new Error('Refused'))
  show(); await screen.findByRole('textbox')
  await userEvent.click(screen.getByRole('button', { name: 'Pounds' }))
  await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Refused')
  expect(localStorage.getItem('reprise.welcome.done')).toBeNull()
  expect(navigate).not.toHaveBeenCalled()
  expect(readWeightUnit()).toBe('kg')
})

it('should_resetToDeviceUnit_when_connectionDropsBeforeApplying', async () => {
  show(); await screen.findByRole('textbox')
  await userEvent.click(screen.getByRole('button', { name: 'Pounds' }))
  act(() => { Object.defineProperty(navigator, 'onLine', { value: false, configurable: true }); window.dispatchEvent(new Event('offline')) })
  expect(screen.getByRole('button', { name: 'Kilograms' })).toHaveAttribute('aria-pressed', 'true')
  expect(screen.getByRole('button', { name: 'Pounds' })).toBeDisabled()
})

it('should_keepDoneUnsetAndAnnounceTheFailure_when_placeRenameFails', async () => {
  vi.spyOn(placeWrites, 'renamePlace').mockRejectedValueOnce(new Error('Storage unavailable'))
  show(); const field = await screen.findByRole('textbox')
  await userEvent.clear(field); await userEvent.type(field, 'Iron Vault')
  await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Storage unavailable')
  expect(localStorage.getItem('reprise.welcome.done')).toBeNull()
  expect(navigate).not.toHaveBeenCalled()
})
it('should_retryAtTheSamePlaceWithoutRenamingAgain_when_sessionCreationFailsAfterRename', async () => {
  vi.spyOn(sessionWrites, 'createSession').mockRejectedValueOnce(new Error('Storage unavailable'))
  show(); const field = await screen.findByRole('textbox')
  await userEvent.clear(field); await userEvent.type(field, 'Iron Vault')
  await userEvent.click(screen.getByRole('button', { name: 'Start an empty session' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Storage unavailable')
  expect(localStorage.getItem('reprise.welcome.done')).toBeNull()
  expect(navigate).not.toHaveBeenCalled()
  expect(await db.outbox.count()).toBe(1)
  await userEvent.click(screen.getByRole('button', { name: 'Start an empty session' }))
  await waitFor(() => expect(navigate).toHaveBeenCalled())
  expect((await db.workoutSessions.toArray())[0]?.data.placeId).toBe(PLACE)
  expect(await db.outbox.count()).toBe(2)
  expect(localStorage.getItem('reprise.welcome.done')).toBe('true')
})
it('should_finishWithoutCrashing_when_devicePreferencesCannotBeStored', async () => {
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('Blocked') })
  show(); await screen.findByRole('textbox')
  await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
  await waitFor(() => expect(navigate).toHaveBeenCalledWith('/routines'))
  expect(screen.queryByRole('alert')).not.toBeInTheDocument()
})

it('should_stayOnTodayAfterSkip_when_welcomeStorageWriteFails', async () => {
  // Given an empty, pulled account and unavailable preference writes.
  await db.routines.clear()
  await db.meta.put({ key: SYNC_META_KEY, cursor: 'end', lastPulledAt: 'now', lastCompletedPullAt: 'now', serverTimeOffsetMs: 0 })
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('Blocked') })
  const welcome = show()
  await screen.findByRole('textbox')
  // When Skip returns to Today in this launch.
  await userEvent.click(screen.getByRole('button', { name: 'Skip' }))
  await waitFor(() => expect(navigate).toHaveBeenCalledWith('/routines'))
  welcome.unmount()
  vi.spyOn(api, 'request').mockResolvedValue({ items: [] })
  renderWithQuery(<MemoryRouter initialEntries={['/routines']}><Routes><Route path="/routines" element={<RoutinesPage />} /><Route path="/welcome" element={<h1>Returned to welcome</h1>} /></Routes></MemoryRouter>)
  // Then Today does not redirect to Welcome again.
  await act(async () => { await new Promise(resolve => setTimeout(resolve, 50)) })
  expect(screen.queryByRole('heading', { name: 'Returned to welcome' })).not.toBeInTheDocument()
  expect(screen.getByRole('heading', { name: 'Today' })).toBeInTheDocument()
})

it('should_offerToResumeExistingDraft_when_startingFromWelcome', async () => {
  await db.workoutSessions.put({ id: 'open', version: 0, updatedAt: '', deletedAt: null, clientUpdatedAt: null,
    data: { status: 'DRAFT', exercises: [] } })
  show()
  await userEvent.click(await screen.findByRole('button', { name: 'Start an empty session' }))
  expect(await screen.findByRole('dialog', { name: 'Session is still open' })).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: 'Resume Session' }))
  await waitFor(() => expect(navigate).toHaveBeenCalledWith('/sessions/open'))
  expect(await db.workoutSessions.count()).toBe(1)
})
