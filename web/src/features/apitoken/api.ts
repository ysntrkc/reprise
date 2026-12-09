import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'

export type ApiToken = components['schemas']['ApiTokenResponse']
export type CreateApiTokenDraft = components['schemas']['CreateApiTokenRequest']
export type CreatedApiToken = components['schemas']['CreatedApiTokenResponse']

export const API_TOKEN_NEEDS_CONNECTION = 'API token changes need a connection'

export function listApiTokens(api: ApiClient): Promise<ApiToken[]> {
  return api.request<ApiToken[]>('/api-tokens')
}

export async function createApiToken(api: ApiClient, draft: CreateApiTokenDraft): Promise<CreatedApiToken> {
  requireOnline(API_TOKEN_NEEDS_CONNECTION)
  return api.request<CreatedApiToken>('/api-tokens', {
    method: 'POST',
    body: JSON.stringify(draft),
  })
}

export async function revokeApiToken(api: ApiClient, id: string): Promise<void> {
  requireOnline(API_TOKEN_NEEDS_CONNECTION)
  await api.request(`/api-tokens/${encodeURIComponent(id)}`, { method: 'DELETE' })
}
