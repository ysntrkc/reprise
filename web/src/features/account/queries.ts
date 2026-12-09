import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { fetchDeletionProfile } from './api'

export const ACCOUNT_PROFILE_KEY = ['account', 'profile'] as const

export function useAccountProfile(
  apiClient: ApiClient = api,
): UseQueryResult<{ deletionScheduledFor: string | null }, Error> {
  return useQuery({
    queryKey: ACCOUNT_PROFILE_KEY,
    queryFn: ({ signal }) => fetchDeletionProfile(apiClient, signal),
  })
}
