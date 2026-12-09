import type { ApiClient } from '../../api/client'
import { setWeightUnit } from '../../theme/preferences'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'

type UserResponse = components['schemas']['UserResponse']
type DeletionScheduleResponse = components['schemas']['DeletionScheduleResponse']

export const DELETION_NEEDS_CONNECTION = 'Requesting deletion needs a connection'
export const CANCEL_DELETION_NEEDS_CONNECTION = 'Cancelling deletion needs a connection'

export async function fetchDeletionProfile(
  api: ApiClient,
  signal?: AbortSignal,
): Promise<{ deletionScheduledFor: string | null; unitSystem?: UserResponse['unitSystem'] }> {
  const me = await api.request<UserResponse>('/users/me')
  if (!signal?.aborted && me.unitSystem != null) setWeightUnit(me.unitSystem === 'IMPERIAL' ? 'lb' : 'kg')
  return {
    deletionScheduledFor: me.deletionScheduledFor == null ? null : me.deletionScheduledFor,
    ...(me.unitSystem != null ? { unitSystem: me.unitSystem } : {}),
  }
}

export async function requestDeletion(
  api: ApiClient,
  password: string,
): Promise<{ deletionScheduledFor: string | null }> {
  requireOnline(DELETION_NEEDS_CONNECTION)
  const res = await api.request<DeletionScheduleResponse>('/account/deletion', {
    method: 'POST',
    body: JSON.stringify({ currentPassword: password }),
  })
  return {
    deletionScheduledFor: res.deletionScheduledFor == null ? null : res.deletionScheduledFor,
  }
}

export async function cancelDeletion(api: ApiClient): Promise<void> {
  requireOnline(CANCEL_DELETION_NEEDS_CONNECTION)
  await api.request('/account/deletion', { method: 'DELETE' })
}
