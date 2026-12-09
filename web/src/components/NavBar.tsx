import { NavLink, useLocation } from 'react-router'
import Icon, { type IconName } from './ui/Icon'
import { TOUCH_MIN_CLASS } from './ui/touch'

/**
 * Train is the routine library — the place you start from — and History is the session log. The
 * routes keep their existing paths; phase 4 rebuilds the screens behind them.
 */
const DESTINATIONS: ReadonlyArray<{ to: string; label: string; icon: IconName }> = [
  { to: '/routines', icon: 'train', label: 'Train' },
  { to: '/sessions', icon: 'history', label: 'History' },
  { to: '/exercises', icon: 'exercises', label: 'Exercises' },
  { to: '/stats', icon: 'stats', label: 'Stats' },
  { to: '/settings', icon: 'settings', label: 'Settings' },
]

/**
 * `/sessions/{id}` is the one route without the bar. `RestTimerBar` there is `sticky bottom-0`, so
 * while the session screen is scrolled into view it pins to the same viewport edge this `fixed` bar
 * occupies and the two overlap; mid-set the rest timer is the one that has to win. `/sessions` and
 * `/sessions/new` keep the bar — the first is a destination, the second redirects to Train.
 */
function isLoggingScreen(pathname: string): boolean {
  // The optional trailing slash is load-bearing, not defensive tidiness: react-router 8 ignores one
  // when matching a route, so `/sessions/{id}/` renders `SessionPage` and its sticky `RestTimerBar`
  // exactly as the unslashed path does. A pattern that disagreed would put both bottom bars on
  // screen at once — the single collision this exclusion exists to prevent.
  const match = /^\/sessions\/([^/]+)\/?$/.exec(pathname)
  return match !== null && match[1] !== 'new'
}

/** The rack editor is a focused form with its own footer actions (spec R7), like the logging screen. */
function isRackEditor(pathname: string): boolean {
  return /^\/settings\/places\/[^/]+\/equipment\/?$/.test(pathname)
}

/**
 * Bottom rather than top: the primary device is a phone held one-handed in a gym, and the bottom
 * edge is the reachable one.
 */
export default function NavBar() {
  const { pathname } = useLocation()
  // The consent page is a full-screen decision about leaving the app; tabs would invite wandering off it.
  if (/^\/reset-password\/?$/.test(pathname) || /^\/routines\/[^/]+\/?$/.test(pathname) || /^\/welcome\/?$/.test(pathname) || isLoggingScreen(pathname) || isRackEditor(pathname) || /^\/stats\/symptoms\/[^/]+\/?$/.test(pathname) || /^\/exercises\/(new\/?|[^/]+\/edit\/?)$/.test(pathname) || pathname.startsWith('/oauth/') || /^\/share\/[^/]+\/?$/.test(pathname)) return null

  return (
    <nav
      // The inset is padding rather than height so the bar's own touch targets stay 56px above the
      // home indicator rather than being partly under it.
      className="fixed inset-x-0 bottom-0 flex border-t border-line bg-surface pb-[env(safe-area-inset-bottom)]"
    >
      {DESTINATIONS.map((destination) => (
        <NavLink
          key={destination.to}
          to={destination.to}
          className={({ isActive }) =>
            `${TOUCH_MIN_CLASS} flex h-14 flex-1 flex-col items-center justify-center gap-0.5 border-t-2 text-[11px] font-semibold ${
              isActive ? 'border-accent text-ink' : 'border-transparent text-ink-dim'
            }`
          }
        >
          <Icon name={destination.icon} className="size-5" />
          {destination.label}
        </NavLink>
      ))}
    </nav>
  )
}
