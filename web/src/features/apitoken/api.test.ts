import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import { createApiToken, listApiTokens, revokeApiToken } from './api'

function client(): ApiClient & { request: ReturnType<typeof vi.fn> } {
  return { request: vi.fn().mockResolvedValue([]), download: vi.fn() } as never
}

beforeEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))
afterEach(() => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  vi.restoreAllMocks()
})

describe('API token requests', () => {
  it('should_listTokens_when_requested', async () => {
    // given
    const api = client()
    // when
    await listApiTokens(api)
    // then
    expect(api.request.mock.calls).toContainEqual(['/api-tokens'])
  })

  it('should_sendNameScopesAndExpiry_when_creating', async () => {
    // given
    const api = client()
    const draft = { name: 'Assistant', scopes: ['sessions:read'] as const, expiresInDays: 90 }
    // when
    await createApiToken(api, { ...draft, scopes: [...draft.scopes] })
    // then
    expect(api.request.mock.calls).toContainEqual(['/api-tokens', {
      method: 'POST', body: JSON.stringify(draft),
    }])
  })

  it('should_sendPlacesReadScope_when_creating', async () => {
    // given
    const api = client()
    const draft = { name: 'Assistant', scopes: ['places:read' as const], expiresInDays: 90 }
    // when
    await createApiToken(api, draft)
    // then
    expect(api.request.mock.calls).toContainEqual(['/api-tokens', {
      method: 'POST', body: JSON.stringify(draft),
    }])
  })

  it('should_encodeId_when_revoking', async () => {
    // given
    const api = client()
    // when
    await revokeApiToken(api, 'id/with space')
    // then
    expect(api.request.mock.calls).toContainEqual(['/api-tokens/id%2Fwith%20space', { method: 'DELETE' }])
  })

  it('should_refuseWritesBeforeRequest_when_offline', async () => {
    // given
    const api = client()
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    // when / then
    await expect(createApiToken(api, { name: 'A', scopes: ['sessions:read'], expiresInDays: 90 })).rejects.toBeInstanceOf(OfflineError)
    await expect(revokeApiToken(api, 'id')).rejects.toBeInstanceOf(OfflineError)
    expect(api.request.mock.calls).toHaveLength(0)
  })
})
