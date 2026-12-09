import { afterEach, describe, expect, it } from 'vitest'
import { clearAccountPreferences } from '../theme/preferences'
import { INSTALL_DISMISSED_KEY, isIosDevice, needsInstallGuide, readInstallDismissed, setInstallDismissed } from './installState'

const IPHONE_SAFARI = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1'
const IPHONE_CHROME = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/126.0 Mobile/15E148 Safari/604.1'
const IPHONE_FIREFOX = 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) FxiOS/127.0 Mobile/15E148 Safari/605.1.15'
const MAC_SAFARI = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15'
const ANDROID_CHROME = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36'

const browser = (userAgent: string, extra: Record<string, unknown> = {}) =>
  ({ userAgent, platform: '', maxTouchPoints: 0, ...extra }) as unknown as Navigator
const browserTab = () => ({ matches: false })
const homeScreenApp = () => ({ matches: true })

afterEach(() => localStorage.clear())

describe('needsInstallGuide', () => {
  it('should_beTrue_when_iPhoneSafariIsNotStandalone', () => {
    expect(needsInstallGuide(browser(IPHONE_SAFARI), browserTab)).toBe(true)
  })

  it('should_beTrue_when_iPadSafariReportsADesktopMacWithTouch', () => {
    // given: iPadOS Safari sends a Mac user agent
    const ipad = browser(MAC_SAFARI, { platform: 'MacIntel', maxTouchPoints: 5 })

    // when / then
    expect(isIosDevice(ipad)).toBe(true)
    expect(needsInstallGuide(ipad, browserTab)).toBe(true)
  })

  it('should_beFalse_when_aDesktopMacHasNoTouch', () => {
    expect(needsInstallGuide(browser(MAC_SAFARI, { platform: 'MacIntel' }), browserTab)).toBe(false)
  })

  it('should_beFalse_when_onAndroid', () => {
    expect(needsInstallGuide(browser(ANDROID_CHROME), browserTab)).toBe(false)
  })

  it('should_beFalse_when_theHomeScreenAppIsOpen', () => {
    // given: iOS standalone sets navigator.standalone; the display-mode query covers the rest
    expect(needsInstallGuide(browser(IPHONE_SAFARI, { standalone: true }), browserTab)).toBe(false)
    expect(needsInstallGuide(browser(IPHONE_SAFARI), homeScreenApp)).toBe(false)
  })

  it('should_beFalse_when_theBrowserIsChromeOrFirefoxOnIos', () => {
    // given: Share > Add to Home Screen is a Safari path; those browsers word it differently
    expect(needsInstallGuide(browser(IPHONE_CHROME), browserTab)).toBe(false)
    expect(needsInstallGuide(browser(IPHONE_FIREFOX), browserTab)).toBe(false)
  })
})

describe('install notice dismissal', () => {
  it('should_hideForGood_when_dismissed', () => {
    // given
    expect(readInstallDismissed()).toBe(false)

    // when
    setInstallDismissed()

    // then
    expect(localStorage.getItem(INSTALL_DISMISSED_KEY)).toBe('true')
    expect(readInstallDismissed()).toBe(true)
  })

  it('should_surviveSignOut_when_accountPreferencesAreCleared', () => {
    // given: dismissed on this phone
    setInstallDismissed()

    // when: signing out wipes the account's preferences
    clearAccountPreferences()

    // then: the phone, not the account, owns this choice
    expect(readInstallDismissed()).toBe(true)
  })
})
