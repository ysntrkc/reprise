import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { listInvites, type InviteSummary } from './api'

export const INVITES_KEY = ['invites'] as const

export function useInvites(
  apiClient: ApiClient = api,
  online = navigator.onLine,
): UseQueryResult<InviteSummary[], Error> {
  return useQuery({
    queryKey: INVITES_KEY,
    queryFn: () => listInvites(apiClient),
    enabled: online,
  })
}
