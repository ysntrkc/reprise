import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { ProblemError } from '../../api/problem'
import ConnectedAssistants from './ConnectedAssistants'

const GRANT = {
  id: 'g1',
  clientName: 'ChatGPT',
  clientHost: 'chatgpt.com',
  scopes: ['sessions:read', 'sessions:write'],
  createdAt: '2026-09-20T12:00:00Z',
  lastUsedAt: '2026-09-30T12:00:00Z',
}

function fakeApi(items: unknown[] = [GRANT]) {
  const request = vi.fn().mockImplementation((_path: string, init?: RequestInit) => {
    if (init?.method === 'DELETE') return Promise.resolve(undefined)
    return Promise.resolve(items)
  })
  return { request, download: vi.fn() } as unknown as ApiClient & { request: typeof request }
}

function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

function renderList(apiClient = fakeApi()) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(<QueryClientProvider client={queryClient}><ConnectedAssistants apiClient={apiClient} /></QueryClientProvider>)
  return { ...view, apiClient, queryClient }
}

beforeEach(() => setOnline(true))
afterEach(() => { setOnline(true); vi.restoreAllMocks() })

describe('ConnectedAssistants', () => {
  it('should_listEachGrant_when_loaded', async () => {
    renderList()
    expect(await screen.findByText('ChatGPT')).toBeInTheDocument()
    expect(screen.getByText('chatgpt.com')).toBeInTheDocument()
    expect(screen.getByText('Sessions: read')).toBeInTheDocument()
    expect(screen.getByText('Sessions: write')).toBeInTheDocument()
    expect(screen.getByText(`Connected ${new Date(GRANT.createdAt).toLocaleDateString()}`)).toBeInTheDocument()
    expect(screen.getByText(`Last used ${new Date(GRANT.lastUsedAt).toLocaleDateString()}`)).toBeInTheDocument()
  })

  it('should_sayNeverUsed_when_noLastUse', async () => {
    renderList(fakeApi([{ ...GRANT, lastUsedAt: undefined }]))
    expect(await screen.findByText('Never used')).toBeInTheDocument()
  })

  it('should_showEmptyState_when_noGrants', async () => {
    renderList(fakeApi([]))
    expect(await screen.findByText('No assistants connected yet.')).toBeInTheDocument()
  })

  it('should_confirmThenRevokeAndRefresh_when_revoking', async () => {
    const { apiClient } = renderList()
    await screen.findByText('ChatGPT')
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ChatGPT' }))
    expect(apiClient.request.mock.calls.some((call) => call[0] === '/oauth/grants/g1')).toBe(false)
    expect(screen.getByText('Revoke this assistant?')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Confirm revoke ChatGPT' }))
    await waitFor(() => expect(apiClient.request.mock.calls).toContainEqual(['/oauth/grants/g1', { method: 'DELETE' }]))
    // invalidating GRANTS_KEY refetches the list: a second GET of it follows the DELETE
    await waitFor(() => {
      const gets = apiClient.request.mock.calls.filter((call) => call[0] === '/oauth/grants')
      expect(gets.length).toBeGreaterThan(1)
    })
  })

  it('should_goBack_when_keepingTheGrant', async () => {
    renderList()
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ChatGPT' }))
    await userEvent.click(screen.getByRole('button', { name: 'Keep ChatGPT' }))
    expect(screen.getByRole('button', { name: 'Revoke ChatGPT' })).toBeInTheDocument()
  })

  it('should_showAlert_when_revokeFails', async () => {
    const apiClient = fakeApi()
    apiClient.request.mockImplementation((_p: string, init?: RequestInit) =>
      init?.method === 'DELETE' ? Promise.reject(new Error('nope')) : Promise.resolve([GRANT]))
    renderList(apiClient)
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ChatGPT' }))
    await userEvent.click(screen.getByRole('button', { name: 'Confirm revoke ChatGPT' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('nope')
  })

  it('should_refreshWithoutAlert_when_grantAlreadyRevokedElsewhere', async () => {
    const apiClient = fakeApi()
    apiClient.request.mockImplementation((_p: string, init?: RequestInit) =>
      init?.method === 'DELETE'
        ? Promise.reject(new ProblemError({ status: 404, title: 'Not Found', detail: 'Grant not found', errors: [] }))
        : Promise.resolve([GRANT]))
    renderList(apiClient)
    await userEvent.click(await screen.findByRole('button', { name: 'Revoke ChatGPT' }))
    await userEvent.click(screen.getByRole('button', { name: 'Confirm revoke ChatGPT' }))
    await waitFor(() => {
      const gets = apiClient.request.mock.calls.filter((call) => call[0] === '/oauth/grants')
      expect(gets.length).toBeGreaterThan(1)
    })
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_disableRevokeWithNeedsConnectionText_when_offline', async () => {
    const { rerender } = renderList()
    const button = await screen.findByRole('button', { name: 'Revoke ChatGPT' })
    setOnline(false)
    await waitFor(() => expect(button).toBeDisabled())
    expect(screen.getByText('Connecting an assistant needs a connection.')).toBeInTheDocument()
    rerender(<div />)
  })

  it('should_showNeedsConnection_when_offlineAndNeverLoaded', () => {
    setOnline(false)
    renderList()
    expect(screen.getByText('The list of assistants needs a connection.')).toBeInTheDocument()
  })

  it('should_showAlert_when_listFails', async () => {
    const apiClient = fakeApi()
    apiClient.request.mockRejectedValue(new Error('server down'))
    renderList(apiClient)
    expect(await screen.findByRole('alert')).toHaveTextContent('server down')
  })
})
