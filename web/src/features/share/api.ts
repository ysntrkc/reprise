import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'

export const SHARE_NEEDS_CONNECTION = 'Sharing needs a connection'
export type SharedRoutine = components['schemas']['SharedRoutinePayload']
export type IncomingShare = components['schemas']['IncomingShareResponse']
export type OutgoingShare = components['schemas']['OutgoingShareResponse']
export type ShareLink = components['schemas']['RoutineShareLinkResponse']

const share = (id: string) => `/routine-shares/${encodeURIComponent(id)}`
const tokenShare = (token: string) => `/routine-shares/token/${encodeURIComponent(token)}`

export async function sendByEmail(api: ApiClient, routineId: string, email: string): Promise<void> {
  requireOnline(SHARE_NEEDS_CONNECTION)
  await api.request(`/routines/${encodeURIComponent(routineId)}/shares`, { method: 'POST', body: JSON.stringify({ email }) })
}

export async function createLink(api: ApiClient, routineId: string, options: { reusable: boolean; expiresInDays: 1 | 7 | 30 }): Promise<ShareLink> {
  requireOnline(SHARE_NEEDS_CONNECTION)
  return api.request<ShareLink>(`/routines/${encodeURIComponent(routineId)}/shares`, { method: 'POST', body: JSON.stringify({ link: options }) })
}

type Page<T> = { items?: T[]; hasMore?: boolean; nextCursor?: string }

// Every page, not the first: a share past it would hide its revoke action. Shares are rate-limited
// (20 a day per sender), so even a long history is a few dozen requests at most.
async function allPages<T>(api: ApiClient, path: string): Promise<T[]> {
  const items: T[] = []
  let cursor: string | undefined
  do {
    const page = await api.request<Page<T>>(cursor == null ? path : `${path}&cursor=${encodeURIComponent(cursor)}`)
    items.push(...(page.items ?? []))
    cursor = page.hasMore === true ? page.nextCursor : undefined
  } while (cursor != null)
  return items
}

export function listIncoming(api: ApiClient): Promise<IncomingShare[]> {
  return allPages<IncomingShare>(api, '/routine-shares/incoming?limit=50')
}

export function listOutgoing(api: ApiClient, routineId: string): Promise<OutgoingShare[]> {
  return allPages<OutgoingShare>(api, `/routine-shares/outgoing?routineId=${encodeURIComponent(routineId)}&limit=50`)
}

export function previewIncoming(api: ApiClient, id: string): Promise<SharedRoutine> {
  return api.request<SharedRoutine>(share(id))
}

export function previewLink(api: ApiClient, token: string): Promise<SharedRoutine> {
  return api.request<SharedRoutine>(tokenShare(token))
}

async function accept(api: ApiClient, path: string): Promise<string> {
  requireOnline(SHARE_NEEDS_CONNECTION)
  const response = await api.request<components['schemas']['AcceptedShareResponse']>(`${path}/accept`, { method: 'POST' })
  if (response.routineId == null || response.routineId === '') throw new Error('The server did not return the added routine.')
  return response.routineId
}

export function acceptIncoming(api: ApiClient, id: string): Promise<string> {
  return accept(api, share(id))
}

export function acceptLink(api: ApiClient, token: string): Promise<string> {
  return accept(api, tokenShare(token))
}

export async function declineIncoming(api: ApiClient, id: string): Promise<void> {
  requireOnline(SHARE_NEEDS_CONNECTION)
  await api.request(`${share(id)}/decline`, { method: 'POST' })
}

export async function revokeShare(api: ApiClient, id: string): Promise<void> {
  requireOnline(SHARE_NEEDS_CONNECTION)
  await api.request(share(id), { method: 'DELETE' })
}
