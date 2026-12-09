import { readLocal, writeLocal } from '../theme/storage'

/**
 * A device key, not an account preference: whether Reprise sits on this phone's Home Screen does
 * not change with who signs in, so `clearAccountPreferences` must leave it alone.
 */
export const INSTALL_DISMISSED_KEY = 'reprise.install.dismissed'

type Media = (query: string) => { matches: boolean }
type Environment = Pick<Navigator, 'userAgent' | 'platform' | 'maxTouchPoints'> & { standalone?: boolean }

// Chrome, Firefox, Edge and Opera on iOS word the Add to Home Screen path differently.
const OTHER_IOS_BROWSER = /CriOS|FxiOS|EdgiOS|OPiOS/

/** iPadOS Safari reports a desktop Mac, so a Mac with a touch screen is an iPad. */
export function isIosDevice(nav: Environment): boolean {
  return /iPhone|iPad|iPod/.test(nav.userAgent) || (nav.platform === 'MacIntel' && nav.maxTouchPoints > 1)
}

export function isStandalone(nav: Environment, mm: Media): boolean {
  return nav.standalone === true || mm('(display-mode: standalone)').matches
}

export function needsInstallGuide(nav: Environment, mm: Media): boolean {
  return isIosDevice(nav) && !OTHER_IOS_BROWSER.test(nav.userAgent) && !isStandalone(nav, mm)
}

// jsdom and old browsers have no matchMedia.
const browserMedia: Media = (query) => window.matchMedia?.(query) ?? { matches: false }

export const onIosDevice = () => isIosDevice(navigator)
export const inHomeScreenApp = () => isStandalone(navigator, browserMedia)
export const shouldShowInstallGuide = () => needsInstallGuide(navigator, browserMedia)

export const readInstallDismissed = () => readLocal(INSTALL_DISMISSED_KEY) != null
export const setInstallDismissed = () => writeLocal(INSTALL_DISMISSED_KEY, 'true')
