import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { listApiTokens, type ApiToken } from './api'

export const API_TOKENS_KEY = ['api-tokens'] as const

export function useApiTokens(
  apiClient: ApiClient = api,
  online = navigator.onLine,
): UseQueryResult<ApiToken[], Error> {
  return useQuery({
    queryKey: API_TOKENS_KEY,
    queryFn: () => listApiTokens(apiClient),
    enabled: online,
  })
}
