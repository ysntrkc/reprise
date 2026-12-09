import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import ErrorBoundary from './ErrorBoundary'

function Broken(): never {
  throw new Error('row 42 has no "performedOn"')
}

describe('ErrorBoundary', () => {
  beforeEach(() => {
    // React reports a caught render error on console.error; silenced so a passing run stays quiet.
    vi.spyOn(console, 'error').mockImplementation(() => {})
  })

  const clipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard')

  afterEach(() => {
    vi.restoreAllMocks()
    // One test removes the clipboard; put back whatever was there so the order cannot matter.
    if (clipboard) Object.defineProperty(navigator, 'clipboard', clipboard)
    else Reflect.deleteProperty(navigator, 'clipboard')
  })

  it('should_renderItsChildren_when_nothingThrows', () => {
    // given / when
    render(
      <ErrorBoundary>
        <p>Today</p>
      </ErrorBoundary>,
    )

    // then
    expect(screen.getByText('Today')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('should_showTheFallback_when_aChildThrowsWhileRendering', () => {
    // given / when
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    )

    // then: the page is replaced by a way out, and the reassurance that matters mid-workout
    const fallback = screen.getByRole('alert')
    expect(fallback).toHaveTextContent('Something broke on this screen')
    expect(fallback).toHaveTextContent('Your workouts are still saved on this phone.')
    expect(screen.getByRole('button', { name: 'Reload' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Copy details' })).toBeInTheDocument()
  })

  it('should_reload_when_reloadIsPressed', async () => {
    // given
    const reload = vi.fn()
    render(
      <ErrorBoundary reload={reload}>
        <Broken />
      </ErrorBoundary>,
    )

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Reload' }))

    // then
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('should_copyTheErrorAndSayWhereToSendIt_when_copyDetailsIsPressed', async () => {
    // given: userEvent installs a clipboard this test can read back
    const user = userEvent.setup()
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    )

    // when
    await user.click(screen.getByRole('button', { name: 'Copy details' }))

    // then: the message that names the fault is on the clipboard, and nothing was sent anywhere
    const copied = await navigator.clipboard.readText()
    expect(copied).toContain('row 42 has no "performedOn"')
    expect(copied).toContain(window.location.pathname)
    expect(await screen.findByText('Copied. Send it to whoever runs your Reprise.')).toBeInTheDocument()
  })

  it('should_offerAWayToAnotherScreen_when_reloadingWouldOnlyFailAgain', () => {
    // given / when: a page that throws on every render. Reload reopens the same address, and an
    // installed app has no address bar to leave it by.
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    )

    // then: a real link, so following it loads the app again at an address that is not this one
    expect(screen.getByRole('link', { name: 'Back to the start' })).toHaveAttribute('href', '/')
  })

  it('should_leaveTheShareTokenOut_when_theFailingPageIsAShareLink', async () => {
    // given: the path of a share link is the link's secret, and these details get sent to someone
    window.history.pushState({}, '', '/share/s3cr3t-token')
    const user = userEvent.setup()
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    )

    // when
    await user.click(screen.getByRole('button', { name: 'Copy details' }))

    // then
    const copied = await navigator.clipboard.readText()
    expect(copied).toContain('Path: /share/…')
    expect(copied).not.toContain('s3cr3t-token')
    window.history.pushState({}, '', '/')
  })

  it('should_showTheDetailsForAManualCopy_when_theClipboardIsRefused', async () => {
    // given: no clipboard at all, as outside a secure context
    const user = userEvent.setup()
    Object.defineProperty(navigator, 'clipboard', { value: undefined, configurable: true })
    render(
      <ErrorBoundary>
        <Broken />
      </ErrorBoundary>,
    )

    // when
    await user.click(screen.getByRole('button', { name: 'Copy details' }))

    // then: the text is on screen to select by hand rather than lost
    expect(await screen.findByText('Select and copy it manually.')).toBeInTheDocument()
    expect(screen.getByText(/row 42 has no "performedOn"/)).toBeInTheDocument()
  })
})
