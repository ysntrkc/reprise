import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import type { ApiClient } from '../../api/client'
import { ProblemError } from '../../api/problem'
import { db } from '../../db/schema'
import MeasurementForm from './MeasurementForm'
import type { BodyMeasurement } from './schema'
import { formatIsoDay } from '../stats/dates'

const ORIGINAL: BodyMeasurement = {
  id: '0199a1b2-c3d4-7000-8000-000000000001',
  measuredOn: '2026-09-22',
  weightKg: 80,
  waistCm: 90,
  version: 4,
  updatedAt: '2026-09-22T08:00:00Z',
}

const COLLIDING: BodyMeasurement = {
  ...ORIGINAL,
  id: '0199a1b2-c3d4-7000-8000-000000000002',
  weightKg: 79,
  waistCm: 88,
  version: 2,
}

const SERVER_COPY: BodyMeasurement = {
  ...ORIGINAL,
  weightKg: 77,
  waistCm: 87,
  version: 5,
  updatedAt: '2026-09-22T09:00:00Z',
}

type FakeApi = ApiClient & { request: ReturnType<typeof vi.fn> }

function conflict(type: string): ProblemError {
  return new ProblemError({
    status: 409,
    type,
    title: 'Conflict',
    detail: 'The measurement could not be saved',
    code: 'CONFLICT',
    errors: [],
  })
}

function renderForm(api: FakeApi, initial: BodyMeasurement = ORIGINAL) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  return render(
    <QueryClientProvider client={queryClient}>
      <MeasurementForm
        apiClient={api}
        initial={initial}
        today="2026-09-22"
      />
    </QueryClientProvider>,
  )
}

async function changeWeight(user: ReturnType<typeof userEvent.setup>) {
  const weight = screen.getByLabelText('Weight (kg)')
  await user.clear(weight)
  await user.type(weight, '81')
  await user.click(screen.getByRole('button', { name: 'Save measurement' }))
}

beforeEach(async () => {
  vi.restoreAllMocks()
  vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(true)
  window.dispatchEvent(new Event('online'))
  await db.outbox.clear()
})

describe('MeasurementForm', () => {
  it('should_disableSubmitAndQueueNothing_when_theDeviceIsOffline', async () => {
    // Given
    vi.spyOn(window.navigator, 'onLine', 'get').mockReturnValue(false)
    window.dispatchEvent(new Event('offline'))
    const request = vi.fn()
    const api = { request, download: vi.fn() } as never as FakeApi

    // When
    renderForm(api)

    // Then
    expect(screen.getByText('Measurements need a connection.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Save measurement' })).toBeDisabled()
    expect(request).not.toHaveBeenCalled()
    expect(await db.outbox.count()).toBe(0)
  })

  it('should_preserveTypedValuesAndEnterEditMode_when_problemTypeEndsInDuplicateResource', async () => {
    // Given: the rejected response is identical to the next test except for `type`
    const user = userEvent.setup()
    const api = {
      request: vi
        .fn()
        .mockRejectedValueOnce(
          conflict('https://reprise.io/errors/duplicate-resource'),
        )
        .mockResolvedValueOnce({
          items: [COLLIDING],
          nextCursor: null,
          hasMore: false,
        }),
      download: vi.fn(),
    } as never as FakeApi
    renderForm(api)

    // When
    await changeWeight(user)

    // Then: 81 is the user's dirty value; untouched waist 88 comes from the colliding record
    expect(
      await screen.findByText('A measurement already existed for this date. You are editing it now.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Weight (kg)')).toHaveValue(81)
    expect(screen.getByLabelText('Waist (cm)')).toHaveValue(88)
    // The day through the shared formatter, not a literal: en-GB's September abbreviation is
    // "Sep" or "Sept" depending on the ICU build, and CI's Node is not this machine's.
    expect(
      screen.getByText(`Editing measurement from ${formatIsoDay('2026-09-22')}`),
    ).toBeInTheDocument()
  })

  it('should_showTheServerValues_when_problemTypeEndsInVersionConflict', async () => {
    // Given: the rejected response is identical to the previous test except for `type`
    const user = userEvent.setup()
    const api = {
      request: vi
        .fn()
        .mockRejectedValueOnce(
          conflict('https://reprise.io/errors/version-conflict'),
        )
        .mockResolvedValueOnce(SERVER_COPY),
      download: vi.fn(),
    } as never as FakeApi
    renderForm(api)

    // When
    await changeWeight(user)

    // Then
    expect(
      await screen.findByText('This measurement changed elsewhere. The server values are shown.'),
    ).toBeInTheDocument()
    expect(screen.getByLabelText('Weight (kg)')).toHaveValue(77)
    expect(screen.getByLabelText('Waist (cm)')).toHaveValue(87)
  })

  it('should_showTheFieldRangeMessage_when_aMeasurementIsOutsideItsAllowedRange', async () => {
    // Given
    const user = userEvent.setup()
    const request = vi.fn()
    const api = { request, download: vi.fn() } as never as FakeApi
    renderForm(api)
    const weight = screen.getByLabelText('Weight (kg)')
    await user.clear(weight)
    await user.type(weight, '19')

    // When
    fireEvent.submit(screen.getByRole('button', { name: 'Save measurement' }).closest('form')!)

    // Then
    expect(await screen.findByText('Weight must be at least 20 kg')).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('should_callOnCancel_when_theUserCancelsAnEdit', async () => {
    // Given
    const user = userEvent.setup()
    const onCancel = vi.fn()
    const api = { request: vi.fn(), download: vi.fn() } as never as FakeApi
    const queryClient = new QueryClient()
    render(
      <QueryClientProvider client={queryClient}>
        <MeasurementForm apiClient={api} today="2026-09-22" onCancel={onCancel} />
      </QueryClientProvider>,
    )

    // When
    await user.click(screen.getByRole('button', { name: 'Cancel' }))

    // Then
    expect(onCancel).toHaveBeenCalledOnce()
  })

  it('should_showTheUnexpectedServerError_when_savingFailsWithoutAConflict', async () => {
    // Given
    const user = userEvent.setup()
    const api = {
      request: vi.fn().mockRejectedValue(new Error('The server is unavailable')),
      download: vi.fn(),
    } as never as FakeApi
    renderForm(api)

    // When
    await changeWeight(user)

    // Then
    expect(await screen.findByRole('alert')).toHaveTextContent('The server is unavailable')
  })

  it('should_refreshAndNotifyTheCaller_when_anEditedMeasurementSaves', async () => {
    // Given
    const user = userEvent.setup()
    const onSaved = vi.fn()
    const api = {
      request: vi.fn().mockResolvedValue({ ...ORIGINAL, weightKg: 81, version: 5 }),
      download: vi.fn(),
    } as never as FakeApi
    const queryClient = new QueryClient()
    const invalidateQueries = vi.spyOn(queryClient, 'invalidateQueries')
    render(
      <QueryClientProvider client={queryClient}>
        <MeasurementForm apiClient={api} initial={ORIGINAL} today="2026-09-22" onSaved={onSaved} />
      </QueryClientProvider>,
    )

    // When
    await changeWeight(user)

    // Then
    expect(await screen.findByText(`Editing measurement from ${formatIsoDay('2026-09-22')}`)).toBeInTheDocument()
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: ['measurements'] })
    expect(onSaved).toHaveBeenCalledWith(expect.objectContaining({ weightKg: 81, version: 5 }))
  })
})

it('should_refuseDeletionOffline_when_anEditIsOpen', async () => {
  vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
  window.dispatchEvent(new Event('offline'))
  const request = vi.fn()
  const api = { request, download: vi.fn() } as never as FakeApi
  renderForm(api)
  await userEvent.click(screen.getByRole('button', { name: 'Delete measurement' }))
  expect(screen.getByText('Delete this measurement?')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: 'Delete' })).toBeDisabled()
  expect(request).not.toHaveBeenCalled()
})
it('should_keepTheEditAndConfirmationUsable_when_deletionFails', async () => {
  const api = { request: vi.fn().mockRejectedValueOnce(new Error('Delete failed')).mockResolvedValueOnce(undefined), download: vi.fn() } as never as FakeApi
  renderForm(api)
  await userEvent.click(screen.getByRole('button', { name: 'Delete measurement' }))
  await userEvent.click(screen.getByRole('button', { name: 'Delete' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('Delete failed')
  expect(screen.getByLabelText('Weight (kg)')).toHaveValue(80)
  expect(screen.getByRole('button', { name: 'Delete' })).toBeEnabled()
  await userEvent.click(screen.getByRole('button', { name: 'Keep' }))
  expect(screen.queryByText('Delete this measurement?')).not.toBeInTheDocument()
})
it('should_deleteTheCurrentServerVersion_when_aSaveConflictRefreshedTheEdit', async () => {
  const request = vi.fn().mockRejectedValueOnce(conflict('https://reprise.io/errors/version-conflict')).mockResolvedValueOnce(SERVER_COPY).mockResolvedValueOnce(undefined)
  const api = { request, download: vi.fn() } as never as FakeApi
  renderForm(api)
  const user = userEvent.setup()
  await changeWeight(user)
  await screen.findByText('This measurement changed elsewhere. The server values are shown.')
  await user.click(screen.getByRole('button', { name: 'Delete measurement' }))
  await user.click(screen.getByRole('button', { name: 'Delete' }))
  expect(request).toHaveBeenLastCalledWith(`/body-measurements/${ORIGINAL.id}`, { method: 'DELETE', headers: { 'If-Match': '5' } })
})


it('should_retryDeleteWithTheRereadVersion_when_deletionConflicts', async () => {
  const request = vi.fn().mockRejectedValueOnce(conflict('https://reprise.io/errors/version-conflict')).mockResolvedValueOnce(SERVER_COPY).mockResolvedValueOnce(undefined)
  renderForm({ request, download: vi.fn() } as never as FakeApi)
  const user = userEvent.setup()
  await user.click(screen.getByRole('button', { name: 'Delete measurement' }))
  await user.click(screen.getByRole('button', { name: 'Delete' }))
  await screen.findByText('This measurement changed elsewhere. The server values are shown.')
  expect(screen.getByLabelText('Weight (kg)')).toHaveValue(77)
  await user.click(screen.getByRole('button', { name: 'Keep' }))
  await user.click(screen.getByRole('button', { name: 'Delete measurement' }))
  await user.click(screen.getByRole('button', { name: 'Delete' }))
  expect(request).toHaveBeenLastCalledWith(`/body-measurements/${ORIGINAL.id}`, { method: 'DELETE', headers: { 'If-Match': '5' } })
})
