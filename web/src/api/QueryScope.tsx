import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { createQueryClient } from './queryClient'

const SIGNED_OUT = 'signed-out'

type Scope = { readonly userId: string | null; readonly client: QueryClient }

interface QueryScopeProps {
  readonly userId: string | null
  readonly children: ReactNode
}

/**
 * One `QueryClient` per signed-in user — spec S5.
 *
 * `signOut` wipes every Dexie table, but a query cache is not a Dexie table, and a rejected refresh
 * ends a session without anyone pressing sign-out. Without this scope one person's numbers would sit
 * in memory for the next.
 *
 * A new client rather than `clear()` on a shared one: TanStack Query 5 builds each component's
 * observer once, against the client it first saw (`useBaseQuery`'s `useState(() => new
 * Observer(client, …))`). A `clear()` from an effect runs after the next user's screens have
 * subscribed — effects run child-first — so it would cancel their fetches and strand their
 * observers on queries the cache no longer holds. Keying the provider remounts every screen against
 * the new client instead, and the old client is cleared once nothing observes it.
 */
export default function QueryScope({ userId, children }: QueryScopeProps) {
  const [scope, setScope] = useState<Scope>(() => ({ userId, client: createQueryClient() }))
  // Adjusting state when a prop changes, during render, as React documents it: the replacement
  // client exists before any child renders against the old one.
  const current = scope.userId === userId ? scope : { userId, client: createQueryClient() }
  if (current !== scope) setScope(current)

  const previous = useRef<QueryClient | null>(null)
  useEffect(() => {
    if (previous.current !== null && previous.current !== current.client) previous.current.clear()
    previous.current = current.client
  }, [current.client])

  return (
    <QueryClientProvider key={userId ?? SIGNED_OUT} client={current.client}>
      {children}
    </QueryClientProvider>
  )
}
