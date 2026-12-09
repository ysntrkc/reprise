import { onlineManager } from '@tanstack/react-query'
import { act, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import MeasurementChart from './MeasurementChart'

const { useMeasurementSeries } = vi.hoisted(() => ({
  useMeasurementSeries: vi.fn(),
}))

vi.mock('./queries', async () => {
  const actual = await vi.importActual('./queries')
  return { ...actual, useMeasurementSeries }
})

afterEach(() => { act(() => onlineManager.setOnline(true)) })

describe('MeasurementChart', () => {
  it('should_renderNoChart_when_theSeriesHasFewerThanTwoPoints', () => {
    // Given
    useMeasurementSeries.mockReturnValue({
      data: {
        field: 'weightKg',
        unit: 'kg',
        points: [{ date: '2026-09-22', value: 80 }],
      },
      isPending: false,
      isError: false,
    })

    // When
    render(<MeasurementChart />)

    // Then
    expect(screen.getByLabelText('Measurement field')).toBeInTheDocument()
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
    expect(screen.getByText('Add another value to see a trend.')).toBeInTheDocument()
  })

  it('should_buildThePickerFromTheSharedFieldInventory_when_rendered', () => {
    // Given
    useMeasurementSeries.mockReturnValue({
      data: { field: 'weightKg', unit: 'kg', points: [] },
      isPending: false,
      isError: false,
    })

    // When
    render(<MeasurementChart />)

    // Then
    expect(screen.getAllByRole('button').map((option) => option.textContent)).toEqual([
      'Weight',
      'Body fat',
      'Waist',
      'Chest',
      'Hip',
      'Arm',
      'Thigh',
      'Neck',
    ])
  })

  it('should_fetchAndLabelTheSelectedField_when_thePickerChanges', async () => {
    // Given
    const user = userEvent.setup()
    useMeasurementSeries.mockReturnValue({
      data: {
        field: 'waistCm',
        unit: 'cm',
        points: [
          { date: '2026-09-01', value: 91 },
          { date: '2026-09-22', value: 89 },
        ],
      },
      isPending: false,
      isError: false,
    })
    render(<MeasurementChart />)

    // When
    await user.click(screen.getByRole('button', { name: 'Waist' }))

    // Then
    expect(useMeasurementSeries).toHaveBeenLastCalledWith('waistCm')
    expect(
      screen.getByRole('img', {
        name: 'Waist over 2 measurements, from 91 cm to 89 cm',
      }),
    ).toBeInTheDocument()
  })
})

it('should_startOnTheLatestMeasurementAndSelectAnEarlierPoint_when_aTrendExists', () => {
  useMeasurementSeries.mockReturnValue({
    data: { field: 'weightKg', unit: 'kg', points: [{ date: '2026-09-01', value: 82 }, { date: '2026-09-22', value: 80 }] },
    isPending: false, isError: false,
  })
  render(<MeasurementChart />)
  expect(screen.getByTestId('measurement-hero')).toHaveTextContent('80 kg')
  fireEvent.keyDown(screen.getByRole('img'), { key: 'ArrowLeft' })
  expect(screen.getByTestId('measurement-hero')).toHaveTextContent('82 kg')
})

it('should_showConnectionRefusalInsteadOfLoading_when_offlineWithoutATrend', () => {
  onlineManager.setOnline(false)
  useMeasurementSeries.mockReturnValue({ data: undefined, isPending: true, isError: false, fetchStatus: 'paused' })
  render(<MeasurementChart />)
  expect(screen.getByText('Measurements need a connection.')).toBeInTheDocument()
  expect(screen.queryByLabelText('Loading measurement trend')).not.toBeInTheDocument()
})
it('should_keepTheTrendWithAnAsOfTime_when_loadedDataGoesOffline', () => {
  onlineManager.setOnline(false)
  useMeasurementSeries.mockReturnValue({
    data: { field: 'weightKg', unit: 'kg', points: [{ date: '2026-09-01', value: 82 }, { date: '2026-09-22', value: 80 }] },
    isPending: false, isError: false, fetchStatus: 'idle', dataUpdatedAt: new Date('2026-10-10T10:20:00Z').getTime(),
  })
  render(<MeasurementChart />)
  expect(screen.getByRole('img')).toBeInTheDocument()
  expect(screen.getByText(/^Offline · as of /)).toBeInTheDocument()
})


it('should_showOnlyTheStaleNotice_when_theTrendRefreshFails', () => {
  useMeasurementSeries.mockReturnValue({ data: { field: 'weightKg', unit: 'kg', points: [] }, isError: true, error: new Error('raw chart failure'), dataUpdatedAt: Date.now(), refetch: vi.fn() })
  render(<MeasurementChart />)
  expect(screen.queryByText('raw chart failure')).not.toBeInTheDocument()
  expect(screen.getByText(/couldn.t refresh/i)).toBeInTheDocument()
})
