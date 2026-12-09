import { QueryClientProvider, type QueryClient } from '@tanstack/react-query'
import { render, type RenderResult } from '@testing-library/react'
import type { ReactElement, ReactNode } from 'react'
import { createQueryClient } from '../api/queryClient'

/** A fresh client per test, retrying without backoff so a retried 5xx settles inside `waitFor`. */
export function createTestQueryClient(): QueryClient {
  return createQueryClient({ retryDelay: 0 })
}

export function queryWrapper(client: QueryClient) {
  return function QueryWrapper({ children }: { readonly children: ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>
  }
}

/** `render` inside a provider that survives `rerender`, because it is passed as the wrapper. */
export function renderWithQuery(
  ui: ReactElement,
  client: QueryClient = createTestQueryClient(),
): RenderResult & { client: QueryClient } {
  const result = render(ui, { wrapper: queryWrapper(client) })
  return { client, ...result }
}
