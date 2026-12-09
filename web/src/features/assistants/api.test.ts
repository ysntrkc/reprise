import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import {
  approveAuthorizationRequest,
  denyAuthorizationRequest,
  getAuthorizationRequest,
  listGrants,
  revokeGrant,
} from './api'

function client(response: unknown = {}): ApiClient & { request: ReturnType<typeof vi.fn> } {
  return { request: vi.fn().mockResolvedValue(response), download: vi.fn() } as never
}

beforeEach(() => Object.defineProperty(navigator, 'onLine', { value: true, configurable: true }))
afterEach(() => {
  Object.defineProperty(navigator, 'onLine', { value: true, configurable: true })
  vi.restoreAllMocks()
})

describe('assistant requests', () => {
  it('should_getTheRequest_when_loading', async () => {
    const api = client()
    await getAuthorizationRequest(api, 'a/b')
    expect(api.request.mock.calls).toContainEqual(['/oauth/requests/a%2Fb'])
  })

  it('should_postScopesAndReturnRedirect_when_approving', async () => {
    const api = client({ redirectTo: 'https://x/cb?code=1' })
    const to = await approveAuthorizationRequest(api, 'id1', ['sessions:read'])
    expect(to).toBe('https://x/cb?code=1')
    expect(api.request.mock.calls).toContainEqual(['/oauth/requests/id1/approve', {
      method: 'POST', body: JSON.stringify({ scopes: ['sessions:read'] }),
    }])
  })

  it('should_returnRedirect_when_denying', async () => {
    const api = client({ redirectTo: 'https://x/cb?error=access_denied' })
    expect(await denyAuthorizationRequest(api, 'id1')).toBe('https://x/cb?error=access_denied')
    expect(api.request.mock.calls).toContainEqual(['/oauth/requests/id1/deny', { method: 'POST' }])
  })

  it('should_throw_when_redirectIsMissing', async () => {
    await expect(approveAuthorizationRequest(client({}), 'id1', ['a'])).rejects.toThrow()
    await expect(denyAuthorizationRequest(client({}), 'id1')).rejects.toThrow()
  })

  it('should_listAndRevokeGrants', async () => {
    const api = client([])
    await listGrants(api)
    await revokeGrant(api, 'g1')
    expect(api.request.mock.calls).toContainEqual(['/oauth/grants'])
    expect(api.request.mock.calls).toContainEqual(['/oauth/grants/g1', { method: 'DELETE' }])
  })

  it('should_refuseWithoutSending_when_offline', async () => {
    Object.defineProperty(navigator, 'onLine', { value: false, configurable: true })
    const api = client()
    await expect(approveAuthorizationRequest(api, 'id1', ['a'])).rejects.toBeInstanceOf(OfflineError)
    await expect(denyAuthorizationRequest(api, 'id1')).rejects.toBeInstanceOf(OfflineError)
    expect(api.request.mock.calls).toHaveLength(0)
  })
})
