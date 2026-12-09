import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { describe, expect, it } from 'vitest'
import type { ReactNode } from 'react'
import SettingsExportPage from './SettingsExportPage'
import SettingsDataPage from './SettingsDataPage'
import SettingsTokensPage from './SettingsTokensPage'

function renderPage(page: ReactNode) {
  render(<QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
    <MemoryRouter>{page}</MemoryRouter>
  </QueryClientProvider>)
}

describe('Settings panels on their inner pages', () => {
  it('should_mountImportDirectlyAfterExport_when_exportPageLoads', () => {
    renderPage(<SettingsExportPage />)
    const exportHeading = screen.getByRole('heading', { name: 'Export training history' })
    const importHeading = screen.getByRole('heading', { name: 'Import training history' })
    expect(exportHeading.closest('section')?.nextElementSibling).toBe(importHeading.closest('section'))
  })
  it('should_mountYourDataSection_when_dataPageLoads', () => {
    renderPage(<SettingsDataPage />)
    expect(screen.getByRole('heading', { name: 'Your data' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Download all my data' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Delete my account' })).toBeInTheDocument()
  })
  it('should_mountApiTokens_when_tokensPageLoads', () => {
    renderPage(<SettingsTokensPage />)
    expect(screen.getByRole('heading', { name: 'API tokens', level: 1 })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Create token' })).toBeInTheDocument()
  })
})
