import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { api } from '../../api/instance'
import { fetchDeletionProfile } from '../account/api'
import { readWeightUnit, setWeightUnit } from '../../theme/preferences'
import UnitProvider, { useWeightUnit } from './UnitProvider'
import { updateWeightUnit } from './api'
import LoggingSection from '../../components/settings/LoggingSection'

beforeEach(() => { localStorage.clear(); Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }); window.dispatchEvent(new Event('online')) })
afterEach(() => vi.restoreAllMocks())

it('should_readDeviceCopyAndOverwriteIt_when_profileArrives', async () => {
  setWeightUnit('lb')
  function Unit() { return <p>{useWeightUnit()}</p> }
  let resolve!: (value: unknown) => void
  vi.spyOn(api, 'request').mockImplementation(() => new Promise((done) => { resolve = done }))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(<QueryClientProvider client={client}><UnitProvider><Unit /></UnitProvider></QueryClientProvider>)
  expect(screen.getByText('lb')).toBeInTheDocument()
  await act(async () => { resolve({ unitSystem: 'METRIC' }); await Promise.resolve() })
  await waitFor(() => expect(screen.getByText('kg')).toBeInTheDocument())
  expect(readWeightUnit()).toBe('kg')
  act(() => { window.dispatchEvent(new Event('storage')) })
  view.unmount()
  client.clear()
})

it('should_ignoreAbsentProfileUnitAndInvalidDeviceValue_when_reading', async () => {
  localStorage.setItem('reprise.units', 'unknown')
  expect(readWeightUnit()).toBe('kg')
  setWeightUnit('lb')
  vi.spyOn(api, 'request').mockResolvedValue({})
  await fetchDeletionProfile(api)
  expect(readWeightUnit()).toBe('lb')
})

it('should_persistOnlySuccessfulWrites_when_updatingTheAccount', async () => {
  const request = vi.spyOn(api, 'request').mockResolvedValue({})
  await updateWeightUnit(api, 'lb')
  expect(request).toHaveBeenCalledWith('/users/me', { method: 'PATCH', body: '{"unitSystem":"IMPERIAL"}' })
  expect(readWeightUnit()).toBe('lb')
  request.mockRejectedValue(new Error('Refused'))
  await expect(updateWeightUnit(api, 'kg')).rejects.toThrow('Refused')
  expect(readWeightUnit()).toBe('lb')
  Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
  request.mockClear()
  await expect(updateWeightUnit(api, 'kg')).rejects.toThrow('Needs a connection')
  expect(request).not.toHaveBeenCalled()
})

it('should_changeTheUnitAndShowFailure_when_usingLoggingSettings', async () => {
  const request = vi.spyOn(api, 'request').mockResolvedValue({})
  render(<LoggingSection />)
  const weights = screen.getByRole('combobox', { name: 'Weights in' })
  expect(weights).toHaveValue('kg')
  await userEvent.selectOptions(weights, 'lb')
  await waitFor(() => expect(weights).toHaveValue('lb'))
  request.mockRejectedValue(new Error('Refused'))
  await userEvent.selectOptions(weights, 'kg')
  expect(await screen.findByRole('alert')).toHaveTextContent('Refused')
  expect(weights).toHaveValue('lb')
  act(() => { Object.defineProperty(navigator, 'onLine', { value: false, configurable: true }); window.dispatchEvent(new Event('offline')) })
  expect(weights).toBeDisabled()
  expect(screen.getByText('Needs a connection')).toBeInTheDocument()
  act(() => { Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }); window.dispatchEvent(new Event('online')) })
  expect(weights).toBeEnabled()
})

it('should_applyImperialProfileAndKeepTheCopy_when_aLaterReadFails', async () => {
  const request = vi.spyOn(api, 'request').mockResolvedValue({ unitSystem: 'IMPERIAL' })
  await fetchDeletionProfile(api)
  expect(readWeightUnit()).toBe('lb')
  request.mockRejectedValue(new Error('No connection'))
  await expect(fetchDeletionProfile(api)).rejects.toThrow('No connection')
  expect(readWeightUnit()).toBe('lb')
})

it('should_renderFromTheCopyImmediately_when_theProfileIsOffline', () => {
  setWeightUnit('lb')
  Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
  window.dispatchEvent(new Event('offline'))
  vi.spyOn(api, 'request').mockRejectedValue(new Error('No connection'))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(<QueryClientProvider client={client}><UnitProvider><LoggingSection /></UnitProvider></QueryClientProvider>)
  expect(screen.getByRole('combobox', { name: 'Weights in' })).toHaveValue('lb')
  expect(screen.getByRole('combobox', { name: 'Weights in' })).toBeDisabled()
  view.unmount()
  client.clear()
})

it('should_applyTheAccountUnitForThisLaunch_when_deviceStorageIsBlocked', async () => {
  vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('Blocked') })
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('Blocked') })
  vi.spyOn(api, 'request').mockResolvedValue({ unitSystem: 'IMPERIAL' })
  await fetchDeletionProfile(api)
  expect(readWeightUnit()).toBe('lb')
  vi.restoreAllMocks()
  setWeightUnit('kg')
})

it('should_useTheNewUnitForThisLaunch_when_anOldCopyCannotBeReplaced', async () => {
  setWeightUnit('kg')
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('Blocked') })
  vi.spyOn(api, 'request').mockResolvedValue({})
  await updateWeightUnit(api, 'lb')
  expect(readWeightUnit()).toBe('lb')
  vi.restoreAllMocks()
  setWeightUnit('kg')
})

it('should_keepThePatchedUnit_when_anEarlierProfileReadResolvesLast', async () => {
  // Given an in-flight profile query returning the old unit.
  let resolve!: (value: unknown) => void
  vi.spyOn(api, 'request').mockImplementation((_path, init) => init?.method === 'PATCH'
    ? Promise.resolve({}) : new Promise(done => { resolve = done }))
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(<QueryClientProvider client={client}><UnitProvider><LoggingSection /></UnitProvider></QueryClientProvider>)
  await waitFor(() => expect(resolve).toBeDefined())
  // When the PATCH finishes before that stale response.
  await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Weights in' }), 'lb')
  await waitFor(() => expect(readWeightUnit()).toBe('lb'))
  await act(async () => { resolve({ unitSystem: 'METRIC' }); await Promise.resolve() })
  // Then neither the device nor the query cache goes back to metric.
  expect(readWeightUnit()).toBe('lb')
  expect(client.getQueryData(['account', 'profile'])).toMatchObject({ unitSystem: 'IMPERIAL' })
  client.clear()
})
