import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { listIncoming, listOutgoing, type IncomingShare, type OutgoingShare } from './api'

export const INCOMING_SHARES_KEY = ['routine-shares', 'incoming'] as const
export const outgoingSharesKey = (routineId: string) => ['routine-shares', 'outgoing', routineId] as const

export function useIncomingShares(apiClient: ApiClient = api, online = navigator.onLine): UseQueryResult<IncomingShare[], Error> {
  return useQuery({ queryKey: INCOMING_SHARES_KEY, queryFn: () => listIncoming(apiClient), enabled: online })
}

export function useOutgoingShares(routineId: string, apiClient: ApiClient = api, online = navigator.onLine): UseQueryResult<OutgoingShare[], Error> {
  return useQuery({ queryKey: outgoingSharesKey(routineId), queryFn: () => listOutgoing(apiClient, routineId), enabled: online })
}
