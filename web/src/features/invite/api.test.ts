import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import { createInvite, listInvites, revokeInvite } from './api'

function client(): ApiClient & { request: ReturnType<typeof vi.fn> } {
  return { request: vi.fn().mockResolvedValue([]), download: vi.fn() } as never
}

beforeEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))
afterEach(() => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  vi.restoreAllMocks()
})

describe('invite requests', () => {
  it('should_listInvites_when_requested', async () => {
    // given
    const api = client()
    // when
    await listInvites(api)
    // then
    expect(api.request.mock.calls).toContainEqual(['/invites'])
  })

  it('should_sendEmailAndExpiry_when_creating', async () => {
    // given
    const api = client()
    // when
    await createInvite(api, { email: 'a@example.com', expiresInDays: 7 })
    // then
    expect(api.request.mock.calls).toContainEqual(['/invites', {
      method: 'POST', body: JSON.stringify({ email: 'a@example.com', expiresInDays: 7 }),
    }])
  })

  it('should_deleteTheInvite_when_revoking', async () => {
    // given
    const api = client()
    // when
    await revokeInvite(api, 'id/1')
    // then
    expect(api.request.mock.calls).toContainEqual(['/invites/id%2F1', { method: 'DELETE' }])
  })

  it('should_refuseWithoutSending_when_offline', async () => {
    // given
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    const api = client()
    // when / then
    await expect(createInvite(api, { expiresInDays: 7 })).rejects.toBeInstanceOf(OfflineError)
    await expect(revokeInvite(api, 'x')).rejects.toBeInstanceOf(OfflineError)
    expect(api.request.mock.calls).toHaveLength(0)
  })
})
