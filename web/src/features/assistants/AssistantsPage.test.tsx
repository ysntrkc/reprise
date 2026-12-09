import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import AssistantsPage from './AssistantsPage'

vi.mock('./api', async (original) => ({
  ...(await original<typeof import('./api')>()),
  listGrants: vi.fn().mockResolvedValue([]),
}))

describe('AssistantsPage', () => {
  it('should_renderBothSectionsAndBackLink', async () => {
    render(
      <QueryClientProvider client={new QueryClient()}>
        <MemoryRouter><AssistantsPage /></MemoryRouter>
      </QueryClientProvider>,
    )
    expect(screen.getByRole('link', { name: /Settings/ })).toHaveAttribute('href', '/settings')
    expect(screen.getByRole('heading', { name: 'AI assistants' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Connected assistants' })).toBeInTheDocument()
    expect(screen.getByRole('heading', { name: 'Connect an assistant' })).toBeInTheDocument()
    expect(await screen.findByText('No assistants connected yet.')).toBeInTheDocument()
  })
})
