import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'

import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { ProblemError } from '../../api/problem'
import { db } from '../../db/schema'
import { api } from '../../api/instance'
import { pullAfterWrite } from '../../db/sync'
import type { SharedRoutine } from './api'
import SharePage from './SharePage'

const { request, pull, log } = vi.hoisted(() => ({ request: vi.fn(), pull: vi.fn(), log: [] as string[] }))
vi.mock('../../api/instance', () => ({ api: { request } }))
vi.mock('../../db/sync', () => ({ pullAfterWrite: pull }))

const VALID_TOKEN = '1234567890123456789012345678901234567890123'
const routine: SharedRoutine = {
  routineName: 'Push A',
  sharedBy: { displayName: 'Alex' },
  description: 'Strength and control.',
  exercises: [
    { name: 'Bench press', kind: 'STRENGTH', targetSets: 3, targetReps: '8', targetRestSeconds: 120, note: 'Pause briefly.' },
    { name: 'Incline press', kind: 'STRENGTH', targetSets: 3, targetReps: '8–12', targetRestSeconds: 90, supersetGroup: 'g1' },
    { name: 'Dead bug', kind: 'HOLD', bodyweight: true, targetSets: 3, targetDurationSeconds: 30, targetRestSeconds: 60, supersetGroup: 'g1' },
  ],
}

function setOnline(value: boolean) {
  act(() => {
    Object.defineProperty(navigator, 'onLine', { value, configurable: true })
    window.dispatchEvent(new Event(value ? 'online' : 'offline'))
  })
}


function Destination() {
  const location = useLocation()
  log.push(`navigate:${location.pathname}`)
  return <p>Destination: {location.pathname}</p>
}

function renderPage(token: string = VALID_TOKEN, nextToken?: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const view = render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[`/share/${token}`]}>
        <Routes>
          <Route path="/share/:token" element={<>{nextToken && <Link to={`/share/${nextToken}`}>Open another share</Link>}<SharePage /></>} />
          <Route path="/routines/:id" element={<Destination />} />
          <Route path="/routines" element={<Destination />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  )
  return { ...view, client }
}

describe('SharePage', () => {
  beforeEach(() => {
    setOnline(true)
    log.length = 0
    request.mockReset()
    pull.mockReset().mockImplementation(() => {
      log.push('pull')
      return Promise.resolve()
    })
    request.mockImplementation((path: string) => {
      if (path.endsWith('/accept')) {
        log.push('accept')
        return Promise.resolve({ routineId: 'r2' })
      }
      return Promise.resolve(routine)
    })
  })

  afterEach(() => {
    setOnline(true)
    vi.restoreAllMocks()
  })

  it('should_renderPreview_when_tokenIsValid', async () => {
    renderPage(VALID_TOKEN)

    expect(await screen.findByRole('heading', { name: 'Push A' })).toBeInTheDocument()
    expect(screen.getByText('From Alex · 3 exercises')).toBeInTheDocument()
    expect(screen.getByText('1 · Bench press')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add to my routines' })).toBeEnabled()
    expect(screen.queryByText('This link is no longer available')).not.toBeInTheDocument()
  })

  it('should_showDeadLinkCopy_when_previewReturns404', async () => {
    request.mockRejectedValue(new ProblemError({ status: 404, title: 'Not Found', detail: 'This link is no longer available', errors: [] }))
    const user = userEvent.setup()

    renderPage(VALID_TOKEN)

    const heading = await screen.findByRole('heading', { name: 'This link is no longer available' })
    expect(heading).toBeInTheDocument()
    expect(heading).toHaveClass('text-[36px]', 'leading-[40px]')
    expect(heading.parentElement).toHaveClass('grid', 'gap-5', 'px-5', 'py-12')
    expect(screen.getByText('Ask the person who shared it for a new link.')).toBeInTheDocument()
    const goTrainButton = screen.getByRole('button', { name: 'Go to Train' })
    expect(goTrainButton).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add to my routines' })).not.toBeInTheDocument()

    await user.click(goTrainButton)
    expect(screen.getByText('Destination: /routines')).toBeInTheDocument()
  })

  it('should_showDeadLinkWithoutNetworkRequest_when_tokenIsMalformed', () => {
    renderPage('bad-token')

    expect(screen.getByRole('heading', { name: 'This link is no longer available' })).toBeInTheDocument()
    expect(screen.getByText('Ask the person who shared it for a new link.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Go to Train' })).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('should_acceptThenPullThenNavigate_when_userAddsToRoutines', async () => {
    let resolvePull!: () => void
    const pullPromise = new Promise<void>((resolve) => {
      resolvePull = resolve
    })
    pull.mockImplementation(() => {
      log.push('pull')
      return pullPromise
    })

    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    await user.click(addButton)

    await vi.waitFor(() => {
      expect(pull).toHaveBeenCalled()
    })

    expect(screen.queryByText('Destination: /routines/r2')).not.toBeInTheDocument()
    expect(log).toEqual(['accept', 'pull'])

    act(() => {
      resolvePull()
    })

    expect(await screen.findByText('Destination: /routines/r2')).toBeInTheDocument()
    expect(log).toEqual(['accept', 'pull', 'navigate:/routines/r2'])
    expect(request).toHaveBeenCalledWith(`/routine-shares/token/${VALID_TOKEN}/accept`, { method: 'POST' })
    expect(pullAfterWrite).toHaveBeenCalledWith(db, api)
  })

  it('should_navigateEvenWhenPullAfterWriteRejects', async () => {
    pull.mockImplementation(() => {
      log.push('pull')
      return Promise.reject(new Error('Sync failed'))
    })
    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    await user.click(addButton)

    expect(await screen.findByText('Destination: /routines/r2')).toBeInTheDocument()
    expect(log).toEqual(['accept', 'pull', 'navigate:/routines/r2'])
  })

  it('should_keepPreviewAndShow422RefusalInline_when_acceptingOwnShare', async () => {
    request.mockImplementation((path: string) => {
      if (path.endsWith('/accept')) {
        return Promise.reject(new ProblemError({ status: 422, title: 'Refused', detail: 'Own share refused', code: 'CANNOT_ACCEPT_OWN_SHARE', errors: [] }))
      }
      return Promise.resolve(routine)
    })
    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    await user.click(addButton)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('You can’t add your own shared routine.')
    expect(screen.getByRole('heading', { name: 'Push A' })).toBeInTheDocument()
    expect(screen.getByText('1 · Bench press')).toBeInTheDocument()
    expect(pull).not.toHaveBeenCalled()
    expect(log).not.toContain('navigate:/routines/r2')
  })

  it('should_showProblemDetail_when_acceptFailsWithAnother422', async () => {
    const user = userEvent.setup()
    renderPage()
    const button = await screen.findByRole('button', { name: 'Add to my routines' })
    request.mockRejectedValueOnce(new ProblemError({ status: 422, title: 'Refused', code: 'OTHER_REFUSAL', detail: 'The routine cannot be copied.', errors: [] }))
    await user.click(button)
    expect(await screen.findByRole('alert')).toHaveTextContent('The routine cannot be copied.')
    expect(screen.getByRole('heading', { name: 'Push A' })).toBeInTheDocument()
  })

  it('should_showDeadLink_when_acceptReturns404AfterPreview', async () => {
    const user = userEvent.setup()
    renderPage()
    const button = await screen.findByRole('button', { name: 'Add to my routines' })
    request.mockRejectedValueOnce(new ProblemError({ status: 404, title: 'Unavailable', code: 'SHARE_NOT_AVAILABLE', detail: 'Share expired.', errors: [] }))
    await user.click(button)
    expect(await screen.findByRole('heading', { name: 'This link is no longer available' })).toBeInTheDocument()
    expect(screen.getByText('Ask the person who shared it for a new link.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Add to my routines' })).not.toBeInTheDocument()
    expect(pull).not.toHaveBeenCalled()
    await user.click(screen.getByRole('button', { name: 'Go to Train' }))
    expect(screen.getByText('Destination: /routines')).toBeInTheDocument()
  })

  it('should_openAnotherTokenAfterAnAccept404', async () => {
    const user = userEvent.setup()
    renderPage(VALID_TOKEN, 'a'.repeat(43))
    const button = await screen.findByRole('button', { name: 'Add to my routines' })
    request.mockRejectedValueOnce(new ProblemError({ status: 404, title: 'Unavailable', detail: 'Share expired.', errors: [] }))
    await user.click(button)
    await screen.findByRole('heading', { name: 'This link is no longer available' })
    await user.click(screen.getByRole('link', { name: 'Open another share' }))
    expect(await screen.findByRole('heading', { name: 'Push A' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add to my routines' })).toBeEnabled()
  })

  it('should_showOfflineMessageAndNotFetchOnOfflineLaunch', async () => {
    setOnline(false)
    renderPage(VALID_TOKEN)

    await act(async () => {})
    expect(screen.getByText('Opening a shared routine needs a connection')).toBeInTheDocument()
    expect(request).not.toHaveBeenCalled()
  })

  it('should_showOfflineMessageAndDisableButton_when_connectionDrops', async () => {
    renderPage(VALID_TOKEN)

    await screen.findByRole('heading', { name: 'Push A' })
    act(() => setOnline(false))

    expect(screen.getByText('Opening a shared routine needs a connection')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Add to my routines' })).toBeDisabled()
  })

  it('should_keepPreviewAndShowErrorInline_when_acceptFailsWithGeneralError', async () => {
    request.mockImplementation((path: string) => {
      if (path.endsWith('/accept')) {
        return Promise.reject(new Error('Network disconnected'))
      }
      return Promise.resolve(routine)
    })
    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    await user.click(addButton)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Network disconnected')
    expect(screen.getByRole('heading', { name: 'Push A' })).toBeInTheDocument()
  })

  it('should_showProblemDetail_when_acceptFailsWithNon422Problem', async () => {
    request.mockImplementation((path: string) => {
      if (path.endsWith('/accept')) {
        return Promise.reject(new ProblemError({ status: 500, title: 'Server Error', detail: 'Could not create routine copy', errors: [] }))
      }
      return Promise.resolve(routine)
    })
    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    await user.click(addButton)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not create routine copy')
    expect(screen.getByRole('heading', { name: 'Push A' })).toBeInTheDocument()
  })

  it('should_showFallbackError_when_acceptFailsWithNonError', async () => {
    const user = userEvent.setup()
    renderPage(VALID_TOKEN)

    const addButton = await screen.findByRole('button', { name: 'Add to my routines' })
    request.mockRejectedValueOnce('raw string rejection')
    await user.click(addButton)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Sharing failed. Try again.')
  })

  it('should_showErrorMessage_when_previewFailsWithNon404', async () => {
    request.mockRejectedValue(new Error('Failed to load shared routine'))

    renderPage(VALID_TOKEN)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Failed to load shared routine')
    expect(screen.queryByRole('heading', { name: 'This link is no longer available' })).not.toBeInTheDocument()
  })
})

