import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { preview } from './importClient'

function fakeApi(): ApiClient & { request: ReturnType<typeof vi.fn> } {
  return { request: vi.fn().mockResolvedValue({}) } as never
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('importClient.preview', () => {
  it('should_sendTheFileAndTheBrowsersTimeZone_asMultipartParts', async () => {
    // Given
    const api = fakeApi()
    const file = new File(['Date'], 'strong.csv', { type: 'text/csv' })
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone

    // When
    await preview(api, file)

    // Then: a FormData body, and no hand-set Content-Type, so the browser owns the boundary
    const [path, init] = api.request.mock.calls[0] as [string, { body: FormData; headers?: unknown }]
    expect(path).toBe('/import/sessions')
    expect(init.body).toBeInstanceOf(FormData)
    expect(init.body.get('file')).toBe(file)
    expect(init.body.get('timeZone')).toBe(zone)
    expect(init.body.has('weightUnit')).toBe(false)
    expect(init.headers).toBeUndefined()
  })

  it('should_omitTheTimeZone_when_theBrowserCannotNameOne', async () => {
    // Given
    vi.spyOn(Intl, 'DateTimeFormat').mockImplementation(
      () => ({ resolvedOptions: () => ({ timeZone: undefined }) }) as never,
    )
    const api = fakeApi()

    // When
    await preview(api, new File(['Date'], 'strong.csv'))

    // Then: the server falls back to UTC rather than being sent an empty part
    const [, init] = api.request.mock.calls[0] as [string, { body: FormData }]
    expect(init.body.has('timeZone')).toBe(false)
  })
})
