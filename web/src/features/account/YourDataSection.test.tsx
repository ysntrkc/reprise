import { render as rtlRender, screen } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactElement } from 'react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { TOUCH_MIN_CLASS } from '../../components/ui/touch'
import { NEEDS_CONNECTION } from '../export/download'
import YourDataSection from './YourDataSection'

// The section holds the deletion control, which reads and invalidates the per-user query cache.
function render(ui: ReactElement) {
  return rtlRender(<QueryClientProvider client={new QueryClient()}>{ui}</QueryClientProvider>)
}

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

function clientReturning(
  value: { blob: Blob; filename: string | null } = {
    blob: new Blob(['archive-data']),
    filename: 'reprise-archive-2026-09-27.zip',
  },
): ApiClient & {
  download: ReturnType<typeof vi.fn>
  request: ReturnType<typeof vi.fn>
} {
  return {
    download: vi.fn().mockResolvedValue(value),
    request: vi.fn().mockRejectedValue(new Error('wrong path')),
  } as never
}

beforeEach(() => {
  setOnline(true)
})

afterEach(() => {
  setOnline(true)
  vi.restoreAllMocks()
})

describe('YourDataSection', () => {
  it('should_downloadArchiveAndSaveWithServerFilename_when_online', async () => {
    // given: a signed-in Settings section and an online browser
    const user = userEvent.setup()
    const blob = new Blob(['archive-data'])
    const apiClient = clientReturning({ blob, filename: 'reprise-archive-2026-09-27.zip' })
    const save = vi.fn()
    render(<YourDataSection apiClient={apiClient} save={save} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download all my data' }))

    // then: use the authenticated binary path, preserving the server filename
    expect(apiClient.download.mock.calls).toEqual([['/export/archive']])
    expect(save).toHaveBeenCalledWith(blob, 'reprise-archive-2026-09-27.zip')
    // The only JSON read is the deletion control's profile query; the archive never goes through it
    expect(apiClient.request.mock.calls).toEqual([['/users/me']])
  })

  it('should_useFallbackFilename_when_serverOmitsFilename', async () => {
    // given
    const user = userEvent.setup()
    const blob = new Blob(['archive-data'])
    const apiClient = clientReturning({ blob, filename: null })
    const save = vi.fn()
    render(<YourDataSection apiClient={apiClient} save={save} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download all my data' }))

    // then
    expect(apiClient.download.mock.calls).toEqual([['/export/archive']])
    expect(save).toHaveBeenCalledWith(blob, 'reprise-archive.zip')
  })

  it('should_showOfflineAlertAndNotAttemptDownload_when_offline', async () => {
    // given: browser is offline
    const user = userEvent.setup()
    const apiClient = clientReturning()
    const save = vi.fn()
    setOnline(false)
    render(<YourDataSection apiClient={apiClient} save={save} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download all my data' }))

    // then: no request sent and alert shown
    expect(apiClient.download.mock.calls).toEqual([])
    expect(save).not.toHaveBeenCalled()
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(NEEDS_CONNECTION)
  })

  it('should_showErrorAndRestoreButton_when_theDownloadFails', async () => {
    // given
    const user = userEvent.setup()
    const apiClient = clientReturning()
    apiClient.download.mockRejectedValue(new Error('server unreachable'))
    render(<YourDataSection apiClient={apiClient} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download all my data' }))

    // then
    expect(await screen.findByRole('alert')).toHaveTextContent('server unreachable')
    expect(screen.getByRole('button', { name: 'Download all my data' })).toBeEnabled()
  })

  it('should_showPendingStateWhileDownloading_when_buttonClicked', async () => {
    // given
    const user = userEvent.setup()
    let resolveDownload: (value: { blob: Blob; filename: string | null }) => void = () => {}
    const downloadPromise = new Promise<{ blob: Blob; filename: string | null }>((resolve) => {
      resolveDownload = resolve
    })
    const apiClient = {
      download: vi.fn().mockReturnValue(downloadPromise),
      request: vi.fn().mockRejectedValue(new Error('wrong path')),
    } as unknown as ApiClient
    render(<YourDataSection apiClient={apiClient} save={vi.fn()} />)

    // when
    await user.click(screen.getByRole('button', { name: 'Download all my data' }))

    // then
    expect(screen.getByRole('button', { name: 'Downloading…' })).toBeDisabled()

    // and cleanup
    resolveDownload({ blob: new Blob(['done']), filename: 'done.zip' })
    expect(await screen.findByRole('button', { name: 'Download all my data' })).toBeEnabled()
  })

  it('should_meetTheTouchFloor_when_renderingButton', () => {
    // given / when
    render(<YourDataSection apiClient={clientReturning()} save={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: 'Download all my data' })).toHaveClass(
      TOUCH_MIN_CLASS,
    )
  })

  it('should_renderDeletionControl_when_yourDataSectionLoads', () => {
    // given / when
    render(<YourDataSection apiClient={clientReturning()} save={vi.fn()} />)

    // then
    expect(screen.getByRole('button', { name: 'Delete my account' })).toBeInTheDocument()
  })
})
