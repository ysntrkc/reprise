import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'

export type AuthorizationRequest = components['schemas']['AuthorizationRequestResponse']
export type Grant = components['schemas']['GrantResponse']

export const ASSISTANT_NEEDS_CONNECTION = 'Connecting an assistant needs a connection'

const requestPath = (id: string) => `/oauth/requests/${encodeURIComponent(id)}`

export function getAuthorizationRequest(api: ApiClient, id: string): Promise<AuthorizationRequest> {
  return api.request<AuthorizationRequest>(requestPath(id))
}

async function redirectFrom(api: ApiClient, path: string, init: RequestInit): Promise<string> {
  requireOnline(ASSISTANT_NEEDS_CONNECTION)
  const response = await api.request<components['schemas']['ConsentRedirectResponse']>(path, init)
  if (response.redirectTo == null || response.redirectTo === '') {
    throw new Error('The server did not say where to go next.')
  }
  return response.redirectTo
}

export function approveAuthorizationRequest(api: ApiClient, id: string, scopes: string[]): Promise<string> {
  return redirectFrom(api, `${requestPath(id)}/approve`, { method: 'POST', body: JSON.stringify({ scopes }) })
}

export function denyAuthorizationRequest(api: ApiClient, id: string): Promise<string> {
  return redirectFrom(api, `${requestPath(id)}/deny`, { method: 'POST' })
}

export function listGrants(api: ApiClient): Promise<Grant[]> {
  return api.request<Grant[]>('/oauth/grants')
}

export async function revokeGrant(api: ApiClient, id: string): Promise<void> {
  requireOnline(ASSISTANT_NEEDS_CONNECTION)
  await api.request(`/oauth/grants/${encodeURIComponent(id)}`, { method: 'DELETE' })
}
