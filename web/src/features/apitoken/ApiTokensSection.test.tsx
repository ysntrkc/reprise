import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router'
import type { ApiClient } from '../../api/client'
import { ProblemError } from '../../api/problem'
import ApiTokensSection from './ApiTokensSection'

const NOW = '2026-09-29T12:00:00Z'
const LATER = '2026-12-28T12:00:00Z'
const token = { id: 't1', name: 'Assistant', tokenPrefix: 'rpr_live_abcdefgh…', scopes: ['sessions:read'], createdAt: NOW, expiresAt: LATER }

function fakeApiClient(items: unknown[] = [token], created: unknown = { ...token, token: 'rpr_live_once' }) {
  const request = vi.fn().mockImplementation((path: string, init?: RequestInit) => {
    if (init?.method === 'POST') return Promise.resolve(created)
    if (init?.method === 'DELETE') return Promise.resolve(undefined)
    if (path === '/api-tokens') return Promise.resolve(items)
    throw new Error('wrong path')
  })
  return { request, download: vi.fn() } as unknown as ApiClient & { request: typeof request }
}

function renderSection(apiClient = fakeApiClient(), queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })) {
  const view = render(<QueryClientProvider client={queryClient}><MemoryRouter><ApiTokensSection apiClient={apiClient} /></MemoryRouter></QueryClientProvider>)
  return { ...view, apiClient, queryClient }
}

function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}

beforeEach(() => setOnline(true))
afterEach(() => { Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }); window.dispatchEvent(new Event('online')); vi.restoreAllMocks() })

async function fillForm(user: ReturnType<typeof userEvent.setup>) {
  await user.type(screen.getByRole('textbox', { name: 'Token name' }), 'Assistant')
  await user.click(screen.getByRole('checkbox', { name: 'Sessions Read' }))
}

describe('API tokens Settings section', () => {
  it('should_showListAndNeverUsed_when_loaded', async () => {
    // given / when
    renderSection()
    // then
    expect(await screen.findByText('rpr_live_abcdefgh…')).toBeInTheDocument()
    expect(screen.getByText('Last used: Never')).toBeInTheDocument()
    expect(screen.getByText('sessions:read')).toBeInTheDocument()
    expect(screen.getByText(/^Expires \d/)).toBeInTheDocument()
  })

  it('should_showEmptyState_when_listIsEmpty', async () => {
    // given / when
    renderSection(fakeApiClient([]))
    // then
    expect(await screen.findByText('No tokens yet.')).toBeInTheDocument()
  })

  it('should_showRelativeLastUse_when_serverProvidesIt', async () => {
    // given / when
    renderSection(fakeApiClient([{ ...token, lastUsedAt: new Date(Date.now() - 2 * 60 * 60_000).toISOString() }]))
    // then
    expect(await screen.findByText('Last used: 2 hours ago')).toBeInTheDocument()
  })

  it('should_offerExplicitResourceScopesAndDefaultExpiry_when_creating', async () => {
    // given / when
    renderSection()
    // then
    for (const resource of ['Exercises', 'Sessions', 'Routines', 'Measurements']) {
      expect(screen.getByRole('checkbox', { name: `${resource} Read` })).toBeInTheDocument()
      expect(screen.getByRole('checkbox', { name: `${resource} Write` })).toBeInTheDocument()
    }
    expect(screen.getByRole('checkbox', { name: 'Analytics Read' })).toBeInTheDocument()
    expect(screen.queryByRole('checkbox', { name: 'Analytics Write' })).not.toBeInTheDocument()
    expect(screen.getByRole('combobox', { name: 'Expires after' })).toHaveValue('90')
    expect(screen.getByRole('textbox', { name: 'Token name' })).toHaveAttribute('maxlength', '80')
    const create = screen.getByRole('button', { name: 'Create token' })
    expect(create).toBeDisabled()
    const user = userEvent.setup()
    await user.type(screen.getByRole('textbox', { name: 'Token name' }), 'A')
    expect(create).toBeDisabled()
    await user.click(screen.getByRole('checkbox', { name: 'Sessions Write' }))
    expect(screen.getByRole('checkbox', { name: 'Sessions Read' })).not.toBeChecked()
    expect(create).toBeEnabled()
  })

  it('should_offerOnlyPlacesRead_and_submitItsScope_when_creating', async () => {
    // given
    const user = userEvent.setup()
    const { apiClient } = renderSection()
    expect(screen.getAllByRole('checkbox', { name: /^Places/ })).toHaveLength(1)
    expect(screen.getByRole('checkbox', { name: 'Places Read' })).toBeInTheDocument()
    expect(screen.queryByRole('checkbox', { name: 'Places Write' })).not.toBeInTheDocument()
    // when
    await user.type(screen.getByRole('textbox', { name: 'Token name' }), 'Assistant')
    await user.click(screen.getByRole('checkbox', { name: 'Places Read' }))
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    // then
    await screen.findByRole('textbox', { name: 'New API token' })
    expect(apiClient.request.mock.calls).toContainEqual([
      '/api-tokens',
      expect.objectContaining({ method: 'POST', body: expect.stringContaining('"scopes":["places:read"]') as string }) as unknown,
    ])
  })

  it('should_warnWhileASymptomScopeIsTicked_and_submitBoth_when_creating', async () => {
    // given
    const user = userEvent.setup()
    const { apiClient } = renderSection()
    const warning = 'These send your health records to whatever assistant this token is given to.'
    const read = screen.getByRole('checkbox', { name: 'Symptom diary Read' })
    const log = screen.getByRole('checkbox', { name: 'Symptom diary Log' })
    expect(read).not.toBeChecked()
    expect(log).not.toBeChecked()
    expect(screen.queryByText(warning)).not.toBeInTheDocument()
    // when: one ticked, then the other, then the first unticked
    await user.click(read)
    // then
    expect(screen.getByText(warning)).toBeInTheDocument()
    expect(read).toHaveAccessibleDescription(warning)
    expect(log).toHaveAccessibleDescription(warning)
    expect(screen.getByRole('status')).toHaveTextContent(warning)
    await user.click(log)
    await user.click(read)
    expect(screen.getByText(warning)).toBeInTheDocument()
    await user.click(log)
    expect(screen.queryByText(warning)).not.toBeInTheDocument()
    expect(screen.getByRole('status')).toHaveTextContent('')
    // when: both ticked and the token created
    await user.type(screen.getByRole('textbox', { name: 'Token name' }), 'Diary')
    await user.click(read)
    await user.click(log)
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    // then
    await screen.findByRole('textbox', { name: 'New API token' })
    expect(apiClient.request.mock.calls).toContainEqual([
      '/api-tokens',
      expect.objectContaining({ method: 'POST', body: expect.stringContaining('"scopes":["symptoms:read","symptoms:write"]') as string }) as unknown,
    ])
  })

  it('should_linkToTheClaudeCodeGuide_when_created', async () => {
    const user = userEvent.setup()
    renderSection()
    await fillForm(user)
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    await screen.findByRole('textbox', { name: 'New API token' })
    expect(screen.getByRole('link', { name: 'How to connect an assistant' })).toHaveAttribute('href', '/settings/assistants?tab=claude-code')
  })

  it('should_revealOnlyOnceAndClearOnDone_when_created', async () => {
    // given
    const user = userEvent.setup()
    const { queryClient, apiClient } = renderSection()
    await fillForm(user)
    // when
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    const field = await screen.findByRole('textbox', { name: 'New API token' })
    expect(field).toHaveValue('rpr_live_once')
    expect(field).toHaveAttribute('readonly')
    expect(screen.getByLabelText('New API token')).toHaveFocus()
    expect(screen.getByText('You will not see this token again.')).toBeInTheDocument()
    expect(JSON.stringify(queryClient.getQueryData(['api-tokens']))).not.toContain('rpr_live_once')
    expect(apiClient.request.mock.calls).toContainEqual(['/api-tokens', expect.objectContaining({ method: 'POST' })])
    await user.click(screen.getByRole('button', { name: 'Done' }))
    // then
    expect(screen.queryByDisplayValue('rpr_live_once')).not.toBeInTheDocument()
    expect(JSON.stringify(queryClient.getQueryCache().getAll().map(q => q.state.data))).not.toContain('rpr_live_once')
  })

  it('should_copySecretAndClearOnUnmount_when_revealed', async () => {
    // given
    const writeText = vi.fn().mockResolvedValue(undefined)
    const user = userEvent.setup()
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    const { unmount, queryClient } = renderSection()
    await fillForm(user)
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    await screen.findByDisplayValue('rpr_live_once')
    // when
    await user.click(screen.getByRole('button', { name: 'Copy' }))
    expect(writeText).toHaveBeenCalledWith('rpr_live_once')
    expect(screen.getByRole('button', { name: 'Copied' })).toBeInTheDocument()
    unmount()
    // then
    expect(JSON.stringify(queryClient.getQueryCache().getAll().map(q => q.state.data))).not.toContain('rpr_live_once')
  })

  it('should_allowManualCopy_when_clipboardIsUnavailable', async () => {
    // given
    const user = userEvent.setup()
    Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true })
    renderSection()
    await fillForm(user)
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    // when
    await user.click(await screen.findByRole('button', { name: 'Copy' }))
    // then
    expect(screen.getByText('Select and copy it manually')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: 'New API token' })).toHaveValue('rpr_live_once')
  })

  it('should_confirmInlineAndAllowKeep_when_revoking', async () => {
    // given
    const user = userEvent.setup()
    const { apiClient } = renderSection()
    await screen.findByText('rpr_live_abcdefgh…')
    // when
    await user.click(screen.getByRole('button', { name: 'Revoke Assistant' }))
    expect(screen.getByText('Revoke this token?')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Keep Assistant' }))
    expect(screen.queryByText('Revoke this token?')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Revoke Assistant' }))
    const confirm = screen.getByText('Revoke this token?').parentElement!
    await user.click(within(confirm).getByRole('button', { name: 'Confirm revoke Assistant' }))
    // then
    await waitFor(() => expect(apiClient.request.mock.calls).toContainEqual(['/api-tokens/t1', { method: 'DELETE' }]))
  })

  it('should_keepConfirmationOpenAndShowAlert_when_revokeFails', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = fakeApiClient()
    apiClient.request.mockImplementation((path: string, init?: RequestInit) => {
      if (init?.method === 'DELETE') {
        return Promise.reject(new ProblemError({ status: 500, title: 'Server Error', detail: 'Could not revoke database row.', errors: [] }))
      }
      if (path === '/api-tokens') return Promise.resolve([token])
      throw new Error('wrong path')
    })
    renderSection(apiClient)
    await screen.findByText('rpr_live_abcdefgh…')

    // when
    await user.click(screen.getByRole('button', { name: 'Revoke Assistant' }))
    expect(screen.getByText('Revoke this token?')).toBeInTheDocument()
    const confirm = screen.getByText('Revoke this token?').parentElement!
    await user.click(within(confirm).getByRole('button', { name: 'Confirm revoke Assistant' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Could not revoke database row.')
    expect(screen.getByText('Revoke this token?')).toBeInTheDocument()
    expect(within(confirm).getByRole('button', { name: 'Confirm revoke Assistant' })).toBeInTheDocument()
    expect(within(confirm).getByRole('button', { name: 'Keep Assistant' })).toBeInTheDocument()
  })

  it('should_showFallbackError_when_revokeFailsWithGenericError', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = fakeApiClient()
    apiClient.request.mockImplementation((path: string, init?: RequestInit) => {
      if (init?.method === 'DELETE') {
        return Promise.reject(new Error('Network failure.'))
      }
      if (path === '/api-tokens') return Promise.resolve([token])
      throw new Error('wrong path')
    })
    renderSection(apiClient)
    await screen.findByText('rpr_live_abcdefgh…')

    // when
    await user.click(screen.getByRole('button', { name: 'Revoke Assistant' }))
    const confirm = screen.getByText('Revoke this token?').parentElement!
    await user.click(within(confirm).getByRole('button', { name: 'Confirm revoke Assistant' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Network failure.')
    expect(screen.getByText('Revoke this token?')).toBeInTheDocument()
  })

  it('should_showProblemDetail_when_createIsRefused', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = fakeApiClient()
    apiClient.request.mockImplementation((_path: string, init?: RequestInit) => init?.method === 'POST'
      ? Promise.reject(new ProblemError({ status: 422, title: 'Unprocessable', detail: 'Ten live tokens already exist.', errors: [] }))
      : Promise.resolve([token]))
    renderSection(apiClient)
    await fillForm(user)
    // when
    await user.click(screen.getByRole('button', { name: 'Create token' }))
    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('Ten live tokens already exist.')
  })

  it('should_disableWritesButKeepCachedList_when_offline', async () => {
    // given
    const queryClient = new QueryClient()
    queryClient.setQueryData(['api-tokens'], [token])
    setOnline(false)
    const apiClient = fakeApiClient()
    renderSection(apiClient, queryClient)
    // when / then
    expect(await screen.findByText('rpr_live_abcdefgh…')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Create token' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Revoke Assistant' })).toBeDisabled()
    expect(screen.getByText('API token changes need a connection.')).toBeInTheDocument()
  })

  it('should_askForConnection_when_offlineListWasNeverLoaded', () => {
    // given
    setOnline(false)
    const apiClient = fakeApiClient()
    // when
    renderSection(apiClient)
    // then
    expect(screen.getByText('The token list needs a connection.')).toBeInTheDocument()
    expect(apiClient.request.mock.calls).toHaveLength(0)
  })
})

it('should_moveTheSinglePrimaryFromCreateToDone_when_tokenIsShownOnce', async () => {
  const user = userEvent.setup()
  renderSection()
  expect(screen.getByRole('button', { name: 'Create token' })).toHaveAttribute('data-variant', 'primary')
  expect(screen.getByRole('button', { name: 'Create token' })).toHaveClass('min-h-14')
  await fillForm(user)
  await user.click(screen.getByRole('button', { name: 'Create token' }))
  expect(await screen.findByRole('button', { name: 'Done' })).toHaveAttribute('data-variant', 'primary')
  expect(screen.getByRole('button', { name: 'Copy' })).toHaveAttribute('data-variant', 'secondary')
})
