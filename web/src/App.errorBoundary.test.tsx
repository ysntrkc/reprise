import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import 'fake-indexeddb/auto'
import App from './App'

// The signed-out app lands on the login page, so a login page that throws is the cheapest way to
// make a real route fail inside the real shell.
vi.mock('./routes/auth/LoginPage', () => ({
  default: () => {
    throw new Error('the login page failed to render')
  },
}))

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
  act(() => { window.dispatchEvent(new Event(value ? 'online' : 'offline')) })
}

describe('App when a route throws while rendering', () => {
  beforeEach(() => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
  })

  afterEach(() => {
    setOnline(true)
    vi.restoreAllMocks()
  })

  it('should_showTheFallbackAndKeepTheOfflineBanner_when_aRouteThrows', async () => {
    // given: offline, so the shell has a banner on screen that a broken page must not take away
    setOnline(false)

    // when
    render(<App />)

    // then: the failed page is replaced, and the shell above it is still there
    expect(await screen.findByText('Something broke on this screen')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Reload' })).toBeInTheDocument()
    expect(screen.getByText(/offline/i)).toBeInTheDocument()
  })
})
