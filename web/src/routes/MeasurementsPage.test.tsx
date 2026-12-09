import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MeasurementsPage from './MeasurementsPage'

const { useMeasurementList, removeMeasurement } = vi.hoisted(() => ({
  useMeasurementList: vi.fn(),
  removeMeasurement: vi.fn(),
}))
vi.mock('../features/measurement/queries', async () => {
  const actual = await vi.importActual('../features/measurement/queries')
  return { ...actual, useMeasurementList }
})
vi.mock('../features/measurement/api', () => ({ removeMeasurement }))

function renderPage() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  })
  return {
    client,
    ...render(
    <QueryClientProvider client={client}>
      <MeasurementsPage />
    </QueryClientProvider>,
    ),
  }
}

function row(id: string, measuredOn: string) {
  return { id, measuredOn, weightKg: 80, version: 0, updatedAt: `${measuredOn}T08:00:00Z` }
}

function pages(...items: object[][]) {
  return {
    data: { pages: items.map((page) => ({ items: page, hasMore: false })), pageParams: [] },
    isPending: false,
    isError: false,
    hasNextPage: false,
    isFetchingNextPage: false,
    fetchNextPage: vi.fn(),
  }
}

beforeEach(() => { vi.clearAllMocks(); vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(true) })
afterEach(() => vi.restoreAllMocks())

describe('MeasurementsPage', () => {
  it('should_inviteTheFirstEntry_when_noMeasurementsExist', () => {
    // Given
    useMeasurementList.mockReturnValue(pages([]))

    // When
    renderPage()

    // Then
    expect(screen.getByText('No measurements yet. Add your first.')).toBeInTheDocument()
    expect(screen.getAllByRole('button', { name: 'Add measurement' })).toHaveLength(1)
    expect(screen.queryByRole('img')).not.toBeInTheDocument()
  })

  it('should_deleteTheSelectedMeasurementAndRefreshTheList_when_deleteIsPressed', async () => {
    // Given
    const user = userEvent.setup()
    const measurement = {
      id: '0199a1b2-c3d4-7000-8000-000000000001',
      measuredOn: '2026-08-22',
      weightKg: 80,
      version: 3,
      updatedAt: '2026-08-22T08:00:00Z',
    }
    useMeasurementList.mockReturnValue(pages([measurement]))
    removeMeasurement.mockResolvedValue(undefined)
    const { client } = renderPage()
    const invalidateQueries = vi.spyOn(client, 'invalidateQueries')

    // When
    await user.click(screen.getByRole('button', { name: /Edit measurement from/ }))
    const sheet = screen.getByRole('dialog', { name: 'Edit measurement' })
    await user.click(within(sheet).getByRole('button', { name: 'Delete measurement' }))
    expect(removeMeasurement).not.toHaveBeenCalled()
    expect(within(sheet).getByText('Delete this measurement?')).toBeInTheDocument()
    await user.click(within(sheet).getByRole('button', { name: 'Delete' }))

    // Then
    await waitFor(() => expect(removeMeasurement).toHaveBeenCalledOnce())
    expect(removeMeasurement).toHaveBeenCalledWith(expect.anything(), measurement.id, 3)
    expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: ['measurements'] })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
  it('should_listEveryLoadedPage_when_olderMeasurementsHaveBeenFetched', () => {
    // Given: two pages already loaded, newest first
    useMeasurementList.mockReturnValue(
      pages([row('newest', '2026-08-22')], [row('oldest', '2026-06-01')]),
    )

    // When
    renderPage()

    // Then
    expect(screen.getAllByRole('listitem')).toHaveLength(2)
    expect(screen.queryByRole('button', { name: 'Load older measurements' })).not.toBeInTheDocument()
  })

  it('should_fetchTheNextPage_when_olderMeasurementsExistAndAreRequested', async () => {
    // Given: a 51st measurement exists beyond the first page
    const user = userEvent.setup()
    const fetchNextPage = vi.fn()
    useMeasurementList.mockReturnValue({
      ...pages([row('newest', '2026-08-22')]),
      hasNextPage: true,
      fetchNextPage,
    })
    renderPage()

    // When
    await user.click(screen.getByRole('button', { name: 'Load older measurements' }))

    // Then
    expect(fetchNextPage).toHaveBeenCalledOnce()
  })
})

it('should_keepTheMeasurementAndReturnFocus_when_deleteOrTheSheetIsCancelled', async () => {
  useMeasurementList.mockReturnValue(pages([row('m1', '2026-08-22')]))
  const user = userEvent.setup()
  renderPage()
  const edit = screen.getByRole('button', { name: /Edit measurement from/ })
  await user.click(edit)
  const sheet = screen.getByRole('dialog', { name: 'Edit measurement' })
  await user.click(within(sheet).getByRole('button', { name: 'Delete measurement' }))
  await user.click(within(sheet).getByRole('button', { name: 'Keep' }))
  expect(within(sheet).queryByText('Delete this measurement?')).not.toBeInTheDocument()
  expect(removeMeasurement).not.toHaveBeenCalled()
  await user.keyboard('{Escape}')
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  expect(edit).toHaveFocus()
})

it('should_openAnAddSheetWithOne56pxPrimary_when_addIsPressed', async () => {
  useMeasurementList.mockReturnValue(pages([]))
  const user = userEvent.setup()
  renderPage()
  await user.click(screen.getByRole('button', { name: 'Add measurement' }))
  const sheet = screen.getByRole('dialog', { name: 'Add measurement' })
  const save = within(sheet).getByRole('button', { name: 'Save measurement' })
  expect(save).toHaveClass('min-h-14')
  expect(save.closest('footer')).not.toBeNull()
  expect(within(sheet).queryByRole('button', { name: 'Delete measurement' })).not.toBeInTheDocument()
})


it('should_focusKeepThenDeleteAndAStableAddButton_when_measurementDeletionChangesTheSheet', async () => {
  useMeasurementList.mockReturnValue(pages([row('m1', '2026-08-22')]))
  removeMeasurement.mockResolvedValue(undefined)
  renderPage()
  const user = userEvent.setup()
  await user.click(screen.getByRole('button', { name: /Edit measurement from/ }))
  await user.click(screen.getByRole('button', { name: 'Delete measurement' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Keep' }))
  await user.click(screen.getByRole('button', { name: 'Keep' }))
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Delete measurement' }))
  await user.click(screen.getByRole('button', { name: 'Delete measurement' }))
  await user.click(screen.getByRole('button', { name: 'Delete' }))
  await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
  expect(document.activeElement).toBe(screen.getByRole('button', { name: 'Add measurement' }))
})

it('should_showOnlyTheStaleNotice_when_theMeasurementListRefreshFails', () => {
  useMeasurementList.mockReturnValue({ ...pages([row('m1', '2026-08-22')]), isError: true, error: new Error('raw list failure'), dataUpdatedAt: Date.now(), refetch: vi.fn() })
  renderPage()
  expect(screen.queryByText('raw list failure')).not.toBeInTheDocument()
  expect(screen.getByText(/couldn.t refresh/i)).toBeInTheDocument()
})
