import { useQuery, type UseQueryResult } from '@tanstack/react-query'
import type { ApiClient } from '../../api/client'
import { api } from '../../api/instance'
import { listReminders, listSubscriptions, type Reminder, type Subscription } from './api'
import { storedSubscriptionId } from './subscribe'

export const REMINDERS_KEY = ['reminders'] as const

export function useReminders(apiClient: ApiClient = api, online = navigator.onLine): UseQueryResult<Reminder[], Error> {
  return useQuery({
    queryKey: REMINDERS_KEY,
    queryFn: () => listReminders(apiClient),
    enabled: online,
  })
}

export const SUBSCRIPTIONS_KEY = ['reminder-subscriptions'] as const

/** The browser list, with the id this browser had on file when the request left. */
export type SubscriptionList = { storedId: string | null; browsers: Subscription[] }

export function useSubscriptions(apiClient: ApiClient, online: boolean): UseQueryResult<SubscriptionList, Error> {
  return useQuery({
    queryKey: SUBSCRIPTIONS_KEY,
    queryFn: async () => {
      const storedId = storedSubscriptionId()
      return { storedId, browsers: await listSubscriptions(apiClient) }
    },
    enabled: online,
    refetchOnMount: 'always',
    retry: false,
  })
}
