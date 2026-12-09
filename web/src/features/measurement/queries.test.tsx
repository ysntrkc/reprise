import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createTestQueryClient, queryWrapper } from '../../test-utils/query'
import { useMeasurementList, useMeasurementSeries } from './queries'

const { listMeasurements, fetchMeasurementSeries } = vi.hoisted(() => ({
  listMeasurements: vi.fn(),
  fetchMeasurementSeries: vi.fn(),
}))

vi.mock('./api', async () => {
  const actual = await vi.importActual('./api')
  return { ...actual, listMeasurements, fetchMeasurementSeries }
})

const wrapper = () => queryWrapper(createTestQueryClient())

beforeEach(() => {
  vi.clearAllMocks()
})

describe('measurement queries', () => {
  it('should_followTheServersCursor_when_anOlderPageIsRequested', async () => {
    // Given: a first page that says there is more, and the cursor to reach it
    const newest = { id: 'newest' }
    const oldest = { id: 'oldest' }
    listMeasurements
      .mockResolvedValueOnce({ items: [newest], nextCursor: 'after-newest', hasMore: true })
      .mockResolvedValueOnce({ items: [oldest], hasMore: false })
    const { result } = renderHook(() => useMeasurementList(25), { wrapper: wrapper() })
    await waitFor(() => expect(result.current.hasNextPage).toBe(true))

    // When
    await act(() => result.current.fetchNextPage())

    // Then: the second request carries the first page's cursor, and the last page ends paging
    await waitFor(() => expect(result.current.hasNextPage).toBe(false))
    expect(listMeasurements).toHaveBeenNthCalledWith(1, expect.anything(), {
      from: null,
      to: null,
      cursor: null,
      limit: 25,
    })
    expect(listMeasurements).toHaveBeenNthCalledWith(2, expect.anything(), {
      from: null,
      to: null,
      cursor: 'after-newest',
      limit: 25,
    })
    expect(result.current.data?.pages.flatMap((page) => page.items)).toEqual([newest, oldest])
  })

  it('should_requestANewSeries_when_theSelectedFieldChanges', async () => {
    // Given
    fetchMeasurementSeries.mockResolvedValue({ field: 'weightKg', unit: 'kg', points: [] })
    const { rerender } = renderHook((field: 'weightKg' | 'waistCm') => useMeasurementSeries(field), {
      initialProps: 'weightKg',
      wrapper: wrapper(),
    })
    await waitFor(() => expect(fetchMeasurementSeries).toHaveBeenCalledTimes(1))

    // When
    rerender('waistCm')

    // Then
    await waitFor(() => expect(fetchMeasurementSeries).toHaveBeenCalledTimes(2))
    expect(fetchMeasurementSeries).toHaveBeenNthCalledWith(
      1,
      expect.anything(),
      'weightKg',
      null,
      null,
    )
    expect(fetchMeasurementSeries).toHaveBeenNthCalledWith(
      2,
      expect.anything(),
      'waistCm',
      null,
      null,
    )
  })
})
