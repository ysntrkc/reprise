import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import { requestExport } from './download'
import { confirm, preview } from './importClient'

/**
 * Both panels reach the server directly, so a lost connection is the ordinary case rather than the
 * exceptional one — this is a gym app. What must not happen is the browser's own "Failed to fetch"
 * reaching a user, in an app whose premise is that it works without a network.
 */
type FakeApi = ApiClient & {
  request: ReturnType<typeof vi.fn>
  download: ReturnType<typeof vi.fn>
}

function unreachable(): FakeApi {
  return {
    request: vi.fn(() => Promise.reject(new Error('the request should never have been sent'))),
    download: vi.fn(() => Promise.reject(new Error('the request should never have been sent'))),
  } as never
}

afterEach(() => {
  vi.unstubAllGlobals()
})

function offline(): void {
  vi.stubGlobal('navigator', { ...navigator, onLine: false })
}

describe('the export and import paths when the device is offline', () => {
  it('should_refuseBeforeSending_when_exportingWithNoConnection', async () => {
    offline()
    const api = unreachable()

    const promise = requestExport(api, {
      resource: 'sessions',
      format: 'CSV',
      profile: 'FULL',
      from: '',
      to: '',
    })
    await expect(promise).rejects.toBeInstanceOf(OfflineError)
    expect(api.download.mock.calls).toEqual([])
  })

  it('should_refuseBeforeSending_when_previewingWithNoConnection', async () => {
    offline()
    const api = unreachable()

    await expect(
      preview(api, new File(['session_id'], 'history.csv', { type: 'text/csv' })),
    ).rejects.toBeInstanceOf(OfflineError)
    expect(api.request.mock.calls).toEqual([])
  })

  it('should_refuseBeforeSending_when_confirmingWithNoConnection', async () => {
    // given: the connection can be lost between the preview and the confirm
    offline()
    const api = unreachable()

    await expect(confirm(api, [{ session_id: 's-1' }], [])).rejects.toBeInstanceOf(OfflineError)
    expect(api.request.mock.calls).toEqual([])
  })

  it('should_sayWhatIsNeeded_when_reportingTheRefusal', async () => {
    offline()

    const promise = requestExport(unreachable(), {
      resource: 'sessions',
      format: 'PDF',
      profile: 'FULL',
      from: '',
      to: '',
    })
    await expect(promise).rejects.toThrow('Exporting and importing need a connection')
  })
})
