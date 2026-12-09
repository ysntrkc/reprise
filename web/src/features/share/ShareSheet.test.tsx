import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { api } from '../../api/instance'
import { ProblemError } from '../../api/problem'
import { db } from '../../db/schema'
import ShareSheet from './ShareSheet'
import { INCOMING_SHARES_KEY, outgoingSharesKey, useIncomingShares } from './queries'

const { request } = vi.hoisted(() => ({ request: vi.fn() }))
vi.mock('../../api/instance', () => ({ api: { request } }))
const token = 'a'.repeat(43)
const link = { id: 's1', url: `/share/${token}`, reusable: false, expiresAt: '2026-10-21T12:00:00Z' }
const active = { id: 's1', kind: 'LINK', status: 'PENDING', reusable: true, acceptedCount: 4, createdAt: '2026-10-14T12:00:00Z', expiresAt: link.expiresAt }
const returnFocus = { current: null }
function renderSheet() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const onClose = vi.fn()
  const sheet = () => <QueryClientProvider client={queryClient}><ShareSheet routineId="r1" returnFocus={returnFocus} onClose={onClose} /></QueryClientProvider>
  return { ...render(sheet()), queryClient, onClose, sheet }
}
function setOnline(value: boolean) {
  Object.defineProperty(navigator, 'onLine', { value, configurable: true })
  window.dispatchEvent(new Event(value ? 'online' : 'offline'))
}
beforeEach(async () => {
  setOnline(true)
  await db.outbox.clear()
  await db.routines.clear()
  await db.routines.put({ id: 'r1', version: 1, updatedAt: 'a', deletedAt: null, clientUpdatedAt: null, data: { name: 'Push A' } })
  request.mockReset()
  request.mockImplementation((_path: string, init?: RequestInit) => Promise.resolve(init?.method === 'POST' ? link : { items: [] }))
  Reflect.deleteProperty(navigator, 'share')
})
afterEach(() => { setOnline(true); vi.restoreAllMocks(); Reflect.deleteProperty(navigator, 'share') })

describe('ShareSheet', () => {
  it('should_sendEmailAndShowNeutralConfirmationAndInvalidate', async () => {
    const user = userEvent.setup()
    const { queryClient } = renderSheet()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    expect(await screen.findByRole('dialog', { name: 'Share Push A' })).toBeInTheDocument()
    await user.type(screen.getByRole('textbox', { name: 'Email address' }), 'friend@example.com')
    await user.click(screen.getByRole('button', { name: 'Send' }))
    expect(await screen.findByRole('status')).toHaveTextContent('Sent, if that address has a Reprise account')
    expect(screen.getByRole('textbox', { name: 'Email address' })).toHaveValue('')
    expect(request).toHaveBeenCalledWith('/routines/r1/shares', { method: 'POST', body: JSON.stringify({ email: 'friend@example.com' }) })
    expect(invalidate).toHaveBeenCalledWith({ queryKey: outgoingSharesKey('r1') })
    expect(screen.getByText('They’ll find it on Train. They have 30 days to add it.')).toBeInTheDocument()
    expect(screen.getByText('Pending sends are not shown in Shared so far.')).toBeInTheDocument()
  })
  it('should_defaultToOnePersonAndSevenDaysAndDiscardLinkOnClose', async () => {
    const user = userEvent.setup()
    const { onClose, unmount, queryClient } = renderSheet()
    await user.click(screen.getByRole('button', { name: 'Create a link' }))
    expect(screen.getByRole('button', { name: 'One person' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: '7 days' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByText('Only people with a Reprise account can add it.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Create link' }))
    expect(await screen.findByText(`${window.location.origin}${link.url}`)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Create link' })).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Copy' })).toHaveFocus()
    expect(screen.queryByRole('button', { name: 'Share' })).not.toBeInTheDocument()
    expect(JSON.stringify(queryClient.getQueryCache().getAll().map(q => q.state.data))).not.toContain(token)
    await user.click(screen.getByRole('button', { name: 'Close' }))
    expect(onClose).toHaveBeenCalledOnce()
    unmount()
    renderSheet()
    await user.click(screen.getByRole('button', { name: 'Create a link' }))
    expect(screen.queryByText(`${window.location.origin}${link.url}`)).not.toBeInTheDocument()
  })
  it('should_copyAndShareCreatedLinkAndSubmitChangedOptions', async () => {
    const user = userEvent.setup()
    const writeText = vi.fn().mockResolvedValue(undefined)
    const share = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })
    Object.defineProperty(navigator, 'share', { value: share, configurable: true })
    renderSheet()
    await user.click(screen.getByRole('button', { name: 'Create a link' }))
    await user.click(screen.getByRole('button', { name: 'Anyone with the link' }))
    await user.click(screen.getByRole('button', { name: '30 days' }))
    await user.click(screen.getByRole('button', { name: 'Create link' }))
    await screen.findByText('Link created')
    expect(request).toHaveBeenCalledWith('/routines/r1/shares', { method: 'POST', body: JSON.stringify({ link: { reusable: true, expiresInDays: 30 } }) })
    await user.click(screen.getByRole('button', { name: 'Copy' }))
    expect(writeText).toHaveBeenCalledWith(`${window.location.origin}${link.url}`)
    await user.click(screen.getByRole('button', { name: 'Share' }))
    expect(share).toHaveBeenCalledWith({ url: `${window.location.origin}${link.url}` })
  })
  it('should_freezeLinkOptionsWhileCreating', async () => {
    const user = userEvent.setup()
    let resolve!: (value: typeof link) => void
    const creation = new Promise<typeof link>(done => { resolve = done })
    request.mockImplementation((_path: string, init?: RequestInit) => init?.method === 'POST' ? creation : Promise.resolve({ items: [] }))
    renderSheet()
    await user.click(screen.getByRole('button', { name: 'Create a link' }))
    await user.click(screen.getByRole('button', { name: 'Create link' }))
    expect(screen.getByRole('button', { name: 'Anyone with the link' })).toBeDisabled()
    expect(screen.getByRole('button', { name: '30 days' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Send to a person' })).toBeDisabled()
    act(() => resolve(link))
    expect(await screen.findByText('One person · expires in 7 days')).toBeInTheDocument()
  })
  it('should_showUnsyncedNoticeInBothModes', async () => {
    await db.outbox.put({ entityType: 'ROUTINE', entityId: 'r1', operation: 'UPSERT', baseVersion: 1, payload: {}, clientUpdatedAt: 'a', queuedAt: 'a', inFlightSince: null })
    const user = userEvent.setup()
    renderSheet()
    expect(await screen.findByText('The last synced version is shared')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Create a link' }))
    expect(screen.getByText('The last synced version is shared')).toBeInTheDocument()
  })
  it('should_showStatusesAndAnsweredNamesAndRevokeAndRefetch', async () => {
    request.mockResolvedValue({ items: [active,
      { ...active, id: 's2', reusable: false, status: 'ACCEPTED', acceptedCount: 1, recipient: { displayName: 'Sam' } },
      { ...active, id: 's3', status: 'EXPIRED', acceptedCount: 2 }, { ...active, id: 's4', status: 'REVOKED', acceptedCount: 0 },
      { id: 'e1', kind: 'EMAIL', status: 'ACCEPTED', recipient: { displayName: 'Jordan' }, createdAt: active.createdAt },
      { id: 'e2', kind: 'EMAIL', status: 'DECLINED', recipient: { displayName: 'Morgan' }, createdAt: active.createdAt },
      { id: 'hidden', kind: 'EMAIL', status: 'PENDING', recipient: { displayName: 'Private' } },
    ] })
    const user = userEvent.setup()
    renderSheet()
    await user.click(screen.getByRole('button', { name: 'Shared so far' }))
    const dialog = screen.getByRole('dialog', { name: 'Shared so far' })
    expect(within(dialog).getByRole('button', { name: 'Close' })).toHaveFocus()
    expect(await within(dialog).findByText('Jordan')).toBeInTheDocument()
    expect(within(dialog).getByText('Morgan')).toBeInTheDocument()
    expect(within(dialog).queryByText('Private')).not.toBeInTheDocument()
    expect(within(dialog).getByText('4 acceptances')).toBeInTheDocument()
    expect(within(dialog).getByText('Active')).toBeInTheDocument()
    expect(within(dialog).getAllByText('Expires 21 Oct · created 14 Oct')).toHaveLength(3)
    expect(within(dialog).getByText('Revoking a link stops new copies. Copies already added stay.')).toBeInTheDocument()
    const reads = request.mock.calls.length
    await user.click(within(dialog).getByRole('button', { name: 'Revoke' }))
    await waitFor(() => expect(request.mock.calls.length).toBeGreaterThan(reads + 1))
    expect(request).toHaveBeenCalledWith('/routine-shares/s1', { method: 'DELETE' })
  })
  it.each([[422, 'Cannot share this routine.'], [429, 'Too many shares today. Try again tomorrow.']])('should_showInlineProblemForStatus%s', async (status, message) => {
    const user = userEvent.setup()
    request.mockImplementation((_path: string, init?: RequestInit) => {
      if (init?.method === 'POST') return Promise.reject(new ProblemError({ status, title: 'Refused', detail: 'Cannot share this routine.', errors: [] }))
      return Promise.resolve({ items: [] })
    })
    renderSheet()
    await user.type(screen.getByRole('textbox', { name: 'Email address' }), 'a@example.com')
    await user.click(screen.getByRole('button', { name: 'Send' }))
    expect(await screen.findByRole('alert')).toHaveTextContent(message)
  })
  it('should_disableWritesAndQueriesOffline', async () => {
    setOnline(false)
    renderSheet()
    expect(screen.getByText('Sharing needs a connection')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Send' })).toBeDisabled()
    await act(async () => {})
    expect(request).not.toHaveBeenCalled()
  })
  it('should_useTheIncomingQueryKeyAndOnlineGate', async () => {
    function Incoming({ online }: { online: boolean }) {
      const query = useIncomingShares(api, online)
      return <p>{query.data?.[0]?.routineName}</p>
    }
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
    request.mockResolvedValue({ items: [{ routineName: 'Shared Push' }] })
    const view = render(<QueryClientProvider client={queryClient}><Incoming online={false} /></QueryClientProvider>)
    expect(request).not.toHaveBeenCalled()
    view.rerender(<QueryClientProvider client={queryClient}><Incoming online /></QueryClientProvider>)
    expect(await screen.findByText('Shared Push')).toBeInTheDocument()
    expect(queryClient.getQueryData(INCOMING_SHARES_KEY)).toEqual([{ routineName: 'Shared Push' }])
  })
})
