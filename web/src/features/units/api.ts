import type { QueryClient } from '@tanstack/react-query'
import { ACCOUNT_PROFILE_KEY } from '../account/queries'
import type { ApiClient } from '../../api/client'
import { requireOnline } from '../../api/offline'
import type { components } from '../../api/types'
import { setWeightUnit } from '../../theme/preferences'
import type { WeightUnit } from './units'

export async function updateWeightUnit(api: ApiClient, unit: WeightUnit, client?: QueryClient): Promise<void> {
  requireOnline('Needs a connection')
  const body: components['schemas']['UpdateProfileRequest'] = {
    unitSystem: unit === 'kg' ? 'METRIC' : 'IMPERIAL',
  }
  await client?.cancelQueries({ queryKey: ACCOUNT_PROFILE_KEY })
  await api.request('/users/me', { method: 'PATCH', body: JSON.stringify(body) })
  client?.setQueryData(ACCOUNT_PROFILE_KEY, (profile: { deletionScheduledFor: string | null } | undefined) => ({
    deletionScheduledFor: profile?.deletionScheduledFor ?? null, unitSystem: body.unitSystem,
  }))
  setWeightUnit(unit)
}
