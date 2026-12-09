import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import { acceptIncoming, acceptLink, createLink, declineIncoming, listIncoming, listOutgoing, previewIncoming, previewLink, revokeShare, sendByEmail, SHARE_NEEDS_CONNECTION } from './api'

function client(response: unknown = {}) {
  const request = vi.fn().mockResolvedValue(response)
  return { api: { request, download: vi.fn() } as unknown as ApiClient, request }
}
beforeEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))
afterEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))

describe('share API', () => {
  it('should_sendEmailAndCreateLinkWithExactBodies', async () => {
    const { api, request } = client({ url: '/share/token' })
    expect(await sendByEmail(api, 'a/b', 'friend@example.com')).toBeUndefined()
    expect(await createLink(api, 'a/b', { reusable: false, expiresInDays: 7 })).toEqual({ url: '/share/token' })
    expect(request.mock.calls).toEqual([
      ['/routines/a%2Fb/shares', { method: 'POST', body: JSON.stringify({ email: 'friend@example.com' }) }],
      ['/routines/a%2Fb/shares', { method: 'POST', body: JSON.stringify({ link: { reusable: false, expiresInDays: 7 } }) }],
    ])
  })
  it('should_followCursorsToTheEnd_when_listingIncomingAndOutgoing', async () => {
    // A link past the first page must stay reachable, or its revoke action is lost with it.
    const request = vi.fn()
      .mockResolvedValueOnce({ items: [{ id: 's1' }], hasMore: true, nextCursor: 'c/1' })
      .mockResolvedValueOnce({ items: [{ id: 's2' }], hasMore: false, nextCursor: 'c2' })
      .mockResolvedValueOnce({ items: [{ id: 'o1' }], hasMore: true, nextCursor: 'd1' })
      .mockResolvedValueOnce({ items: [{ id: 'o2' }], hasMore: false })
    const api = { request, download: vi.fn() } as unknown as ApiClient
    expect(await listIncoming(api)).toEqual([{ id: 's1' }, { id: 's2' }])
    expect(await listOutgoing(api, 'a/b')).toEqual([{ id: 'o1' }, { id: 'o2' }])
    expect(request.mock.calls).toEqual([
      ['/routine-shares/incoming?limit=50'],
      ['/routine-shares/incoming?limit=50&cursor=c%2F1'],
      ['/routine-shares/outgoing?routineId=a%2Fb&limit=50'],
      ['/routine-shares/outgoing?routineId=a%2Fb&limit=50&cursor=d1'],
    ])
    expect(await listIncoming(client().api)).toEqual([])
    expect(await listOutgoing(client().api, 'r')).toEqual([])
  })
  it('should_previewAddressedSharesAndTokens', async () => {
    const { api, request } = client({ name: 'Push A' })
    expect(await previewIncoming(api, 'a/b')).toEqual({ name: 'Push A' })
    expect(await previewLink(api, 'a/b')).toEqual({ name: 'Push A' })
    expect(request.mock.calls).toEqual([['/routine-shares/a%2Fb'], ['/routine-shares/token/a%2Fb']])
  })
  it('should_acceptDeclineAndRevokeWithExactMethods', async () => {
    const { api, request } = client({ routineId: 'copy' })
    expect(await acceptIncoming(api, 'a/b')).toBe('copy')
    expect(await acceptLink(api, 'a/b')).toBe('copy')
    expect(await declineIncoming(api, 'a/b')).toBeUndefined()
    expect(await revokeShare(api, 'a/b')).toBeUndefined()
    expect(request.mock.calls).toEqual([
      ['/routine-shares/a%2Fb/accept', { method: 'POST' }],
      ['/routine-shares/token/a%2Fb/accept', { method: 'POST' }],
      ['/routine-shares/a%2Fb/decline', { method: 'POST' }],
      ['/routine-shares/a%2Fb', { method: 'DELETE' }],
    ])
  })
  it('should_refuseMissingAcceptedRoutineId', async () => {
    await expect(acceptIncoming(client().api, 's')).rejects.toThrow()
    await expect(acceptLink(client({ routineId: '' }).api, 's')).rejects.toThrow()
  })
  it('should_refuseEveryWriteOfflineWithoutRequesting', async () => {
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    const { api, request } = client()
    for (const write of [() => sendByEmail(api, 'r', 'a@b.c'), () => createLink(api, 'r', { reusable: true, expiresInDays: 30 }),
      () => acceptIncoming(api, 's'), () => acceptLink(api, 's'), () => declineIncoming(api, 's'), () => revokeShare(api, 's')]) {
      await expect(write()).rejects.toBeInstanceOf(OfflineError)
      await expect(write()).rejects.toThrow(SHARE_NEEDS_CONNECTION)
    }
    expect(request).not.toHaveBeenCalled()
  })
})
