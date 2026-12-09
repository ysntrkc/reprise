import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createRef } from 'react'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { INSTALL_DISMISSED_KEY } from '../lib/installState'
import { clearAccountPreferences } from '../theme/preferences'
import InstallNotice from './InstallNotice'

const IPHONE_SAFARI = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1'
const MAC_SAFARI = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15'

beforeEach(() => localStorage.removeItem(INSTALL_DISMISSED_KEY))
afterEach(() => vi.restoreAllMocks())

const renderNotice = () => render(<MemoryRouter><InstallNotice /></MemoryRouter>)

describe('InstallNotice', () => {
  it('should_showTheNotice_when_iPhoneSafariIsNotStandalone', () => {
    // given
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_SAFARI)

    // when
    renderNotice()

    // then
    expect(screen.getByRole('region', { name: /Add Reprise to your Home Screen so iPhone keeps your logged sets/ })).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Why and how' })).toHaveAttribute('href', '/settings/install')
  })

  it('should_showNothing_when_onDesktop', () => {
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(MAC_SAFARI)

    renderNotice()

    expect(screen.queryByRole('region')).not.toBeInTheDocument()
  })

  it('should_showNothing_when_theHomeScreenAppIsOpen', () => {
    // given
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_SAFARI)
    vi.stubGlobal('matchMedia', () => ({ matches: true }))

    // when
    renderNotice()

    // then
    expect(screen.queryByRole('region')).not.toBeInTheDocument()
    vi.unstubAllGlobals()
  })

  it('should_hideAndStayHiddenAfterSignOut_when_notNowIsPressed', async () => {
    // given
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_SAFARI)
    const first = renderNotice()

    // when
    await userEvent.click(screen.getByRole('button', { name: 'Not now' }))

    // then: gone now, and gone on the next launch even after the account was signed out
    expect(screen.queryByRole('region')).not.toBeInTheDocument()
    first.unmount()
    clearAccountPreferences()
    renderNotice()
    expect(screen.queryByRole('region')).not.toBeInTheDocument()
  })
})


it('should_focusTheNextLiveControl_when_theNoticeIsDismissed', async () => {
  vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(IPHONE_SAFARI)
  const returnFocus = createRef<HTMLButtonElement>()
  render(<MemoryRouter><InstallNotice returnFocus={returnFocus} /><button ref={returnFocus} type="button">Start workout</button></MemoryRouter>)
  await userEvent.click(screen.getByRole('button', { name: 'Not now' }))
  expect(screen.getByRole('button', { name: 'Start workout' })).toHaveFocus()
})
