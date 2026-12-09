import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { expect, it, vi } from 'vitest'
import SettingsExportPage from './SettingsExportPage'

const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('../api/instance', () => ({ api: { request, download: vi.fn() } }))
vi.mock('../db/sync', () => ({ pullAfterWrite: vi.fn().mockResolvedValue(undefined) }))

it('should_handTheSinglePrimaryToImportOnlyAfterEveryNameIsAnswered_andRestoreItAfterSuccess', async () => {
  request.mockResolvedValueOnce({
    profile: 'FULL', foreign: false, rowCount: 1, rows: [{ session_id: 's1' }],
    mappedColumns: [], ignoredColumns: [], problems: [], notices: [],
    unresolvedNames: [{ name: 'Bench', suggestions: [] }, { name: 'Mystery', suggestions: [] }],
  }).mockResolvedValueOnce({ created: 1, updated: 0, skipped: 0 })
  const user = userEvent.setup()
  render(<MemoryRouter><SettingsExportPage /></MemoryRouter>)
  const download = screen.getByRole('button', { name: 'Download history' })
  expect(download).toHaveAttribute('data-variant', 'primary')
  await user.upload(screen.getByLabelText('History file'), new File(['rows'], 'history.csv', { type: 'text/csv' }))
  const confirm = await screen.findByRole('button', { name: 'Import history' })
  expect(confirm).toBeDisabled()
  expect(confirm).toHaveAttribute('data-variant', 'secondary')
  await user.click(screen.getByRole('radio', { name: 'Skip Bench' }))
  expect(download).toHaveAttribute('data-variant', 'primary')
  expect(confirm).toBeDisabled()
  await user.click(screen.getByRole('radio', { name: 'Skip Mystery' }))
  await waitFor(() => expect(download).toHaveAttribute('data-variant', 'secondary'))
  expect(confirm).toBeEnabled()
  expect(confirm).toHaveAttribute('data-variant', 'primary')
  expect(confirm).toHaveClass('min-h-14')
  await user.click(confirm)
  expect(await screen.findByRole('status')).toHaveTextContent('Created 1 · Updated 0 · Skipped 0')
  await waitFor(() => expect(download).toHaveAttribute('data-variant', 'primary'))
  expect(confirm).toHaveAttribute('data-variant', 'secondary')
})
