import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'

export type InviteSummary = components['schemas']['InviteSummaryResponse']
export type CreateInviteDraft = components['schemas']['CreateInviteRequest']
export type CreatedInvite = components['schemas']['InviteResponse']

export const INVITE_NEEDS_CONNECTION = 'Invites need a connection.'

export function listInvites(api: ApiClient): Promise<InviteSummary[]> {
  return api.request<InviteSummary[]>('/invites')
}

export async function createInvite(api: ApiClient, draft: CreateInviteDraft): Promise<CreatedInvite> {
  requireOnline(INVITE_NEEDS_CONNECTION)
  return api.request<CreatedInvite>('/invites', {
    method: 'POST',
    body: JSON.stringify(draft),
  })
}

export async function revokeInvite(api: ApiClient, id: string): Promise<void> {
  requireOnline(INVITE_NEEDS_CONNECTION)
  await api.request(`/invites/${encodeURIComponent(id)}`, { method: 'DELETE' })
}
