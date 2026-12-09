import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { listGrants, type Grant } from './api'

export const GRANTS_KEY = ['oauth-grants'] as const

export function useGrants(
  apiClient: ApiClient = api,
  online = navigator.onLine,
): UseQueryResult<Grant[], Error> {
  return useQuery({
    queryKey: GRANTS_KEY,
    queryFn: () => listGrants(apiClient),
    enabled: online,
  })
}
