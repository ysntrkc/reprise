import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { setWeightUnit } from '../../theme/preferences'
import MeasurementForm from '../measurement/MeasurementForm'
import MeasurementList from '../measurement/MeasurementList'
import type { BodyMeasurement } from '../measurement/schema'

const original: BodyMeasurement = { id: 'measurement', version: 0, updatedAt: '2026-10-09T00:00:00Z', measuredOn: '2026-10-09', weightKg: 60, waistCm: 90 }
beforeEach(() => { localStorage.clear(); setWeightUnit('lb'); vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true) })
afterEach(() => { localStorage.clear(); vi.restoreAllMocks() })

it('should_displayPoundsAndSendKg_when_bodyWeightIsEdited', async () => {
  const request = vi.fn<ApiClient['request']>().mockResolvedValue({ ...original, weightKg: 61.23 })
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(<QueryClientProvider client={client}><MeasurementForm initial={original} today="2026-10-09" apiClient={{ request, download: vi.fn() } as never} /></QueryClientProvider>)
  const weight = screen.getByRole('spinbutton', { name: 'Weight (lb)' })
  expect(weight).toHaveValue(132.3)
  await userEvent.clear(weight)
  await userEvent.type(weight, '135')
  await userEvent.click(screen.getByRole('button', { name: 'Save measurement' }))
  await waitFor(() => expect(request).toHaveBeenCalled())
  expect(JSON.parse(request.mock.calls[0]![1]!.body as string)).toMatchObject({ weightKg: 61.23, waistCm: 90 })
  await waitFor(() => expect(weight).toHaveValue(135))
  client.clear()
})

it('should_nameTheBoundInPounds_when_bodyWeightIsOutOfRange', async () => {
  const client = new QueryClient()
  render(<QueryClientProvider client={client}><MeasurementForm today="2026-10-09" /></QueryClientProvider>)
  const weight = screen.getByRole('spinbutton', { name: 'Weight (lb)' })
  fireEvent.input(weight, { target: { value: '1' } })
  fireEvent.submit(weight.closest('form')!)
  expect(await screen.findByText('Weight must be at least 44.1 lb')).toBeInTheDocument()
  client.clear()
})

it('should_leaveLengthsInCm_when_measurementListShowsPounds', () => {
  render(<MeasurementList items={[original]} onEdit={vi.fn()} />)
  expect(screen.getByText('Weight 132.3 lb · Waist 90 cm')).toBeInTheDocument()
  expect(document.body.innerHTML).not.toMatch(/\bkg\b/)
})

it('should_preserveTheKgDraft_when_theProfileChangesUnitsDuringAnEdit', async () => {
  const client = new QueryClient()
  render(<QueryClientProvider client={client}><MeasurementForm initial={original} today="2026-10-09" /></QueryClientProvider>)
  const input = screen.getByRole('spinbutton', { name: 'Weight (lb)' })
  await userEvent.clear(input)
  await userEvent.type(input, '135')
  act(() => { setWeightUnit('kg') })
  expect(screen.getByRole('spinbutton', { name: 'Weight (kg)' })).toHaveValue(61.23)
  client.clear()
})

it('should_keepUntouchedKgExact_when_aPoundUserEditsAnotherField', async () => {
  const request = vi.fn<ApiClient['request']>().mockResolvedValue({ ...original, waistCm: 91 })
  const client = new QueryClient()
  render(<QueryClientProvider client={client}><MeasurementForm initial={original} today="2026-10-09" apiClient={{ request, download: vi.fn() } as never} /></QueryClientProvider>)
  await userEvent.clear(screen.getByRole('spinbutton', { name: 'Waist (cm)' }))
  await userEvent.type(screen.getByRole('spinbutton', { name: 'Waist (cm)' }), '91')
  await userEvent.click(screen.getByRole('button', { name: 'Save measurement' }))
  await waitFor(() => expect(request).toHaveBeenCalled())
  expect(JSON.parse(request.mock.calls[0]![1]!.body as string)).toMatchObject({ weightKg: 60, waistCm: 91 })
  client.clear()
})
