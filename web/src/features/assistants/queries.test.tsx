import { describe, expect, it, vi } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import type { ApiClient } from '../../api/client'
import { GRANTS_KEY, useGrants } from './queries'

function wrapper({ children }: { children: ReactNode }) {
  return <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>{children}</QueryClientProvider>
}

describe('useGrants', () => {
  it('should_fetchGrants_when_online', async () => {
    const request = vi.fn().mockResolvedValue([{ id: 'g1' }])
    const client = { request } as unknown as ApiClient
    const { result } = renderHook(() => useGrants(client, true), { wrapper })
    await waitFor(() => expect(result.current.data).toEqual([{ id: 'g1' }]))
    expect(request).toHaveBeenCalledWith('/oauth/grants')
    expect(GRANTS_KEY).toEqual(['oauth-grants'])
  })

  it('should_notFetch_when_offline', () => {
    const request = vi.fn()
    const client = { request } as unknown as ApiClient
    renderHook(() => useGrants(client, false), { wrapper })
    expect(request).not.toHaveBeenCalled()
  })
})
